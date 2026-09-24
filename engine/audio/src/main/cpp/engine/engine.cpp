#include "trackforge_engine.h"
#include "decode_lane.h"
#include "loop_xfade.h"

#include <oboe/Oboe.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

namespace trackforge {
namespace {

constexpr float kPi = 3.14159265358979323846f;

}  // namespace

const char* EngineVersion() {
    return "0.10.0-m3-variant-swap";
}

// --- Engine::Impl -------------------------------------------------------------

class Engine::Impl : public oboe::AudioStreamDataCallback {
    friend class Engine;

public:
    Impl() = default;

    ~Impl() {
        CloseStream();
        if (primary_) primary_->Release();
        if (next_) next_->Release();
        ClearStemsUnlocked();
        ClearIncomingStemsUnlocked();
    }

    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        AbortTransitionUnlocked();
        StopPrimaryUnlocked();
        ClearStemsUnlocked();
        ClearIncomingStemsUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        next_duration_ms_ = 0;

        prepared_uri_ = uri ? uri : "";
        duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        transition_complete_.store(false, std::memory_order_release);
        if (primary_) {
            primary_->Release();
            primary_.reset();
        }
        has_primary_.store(false, std::memory_order_release);
        ClearLoopUnlocked();
    }

    void PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        AbortTransitionUnlocked();
        StopPrimaryUnlocked();
        ClearStemsUnlocked();
        ClearIncomingStemsUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        next_duration_ms_ = 0;

        prepared_uri_ = uri ? uri : "";
        duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        transition_complete_.store(false, std::memory_order_release);

        primary_ = std::make_unique<DecodeLane>();
        const bool opened = primary_->Open(fd, prepared_uri_.c_str(), duration_ms, start_position_ms);
        has_primary_.store(true, std::memory_order_release);
        if (duration_ms_.load(std::memory_order_relaxed) <= 0) {
            const int64_t from_file = primary_->DurationMs();
            if (from_file > 0) duration_ms_.store(from_file, std::memory_order_release);
        }
        (void)opened;

        const int rate = primary_->SourceSampleRate();
        if (rate > 0) desired_sample_rate_ = rate;
        if (stream_ && stream_->getSampleRate() != desired_sample_rate_) {
            CloseStreamUnlocked();
        }

        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
        ClearLoopUnlocked();
    }

    void PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (xfade_active_.load(std::memory_order_acquire) ||
            variant_swap_active_.load(std::memory_order_acquire)) {
            ::close(fd);
            return;
        }
        ClearIncomingStemsUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        next_uri_ = uri ? uri : "";
        next_duration_ms_ = duration_ms < 0 ? 0 : duration_ms;
        next_ = std::make_unique<DecodeLane>();
        const bool opened = next_->Open(fd, next_uri_.c_str(), next_duration_ms_, start_position_ms);
        if (next_duration_ms_ <= 0) {
            const int64_t from_file = next_->DurationMs();
            if (from_file > 0) next_duration_ms_ = from_file;
        }
        if (sample_rate_ > 0) {
            next_->SetOutputRate(sample_rate_);
        } else if (desired_sample_rate_ > 0) {
            next_->SetOutputRate(desired_sample_rate_);
        }
        has_next_.store(opened || next_->IsOpen(), std::memory_order_release);
        gapless_armed_.store(false, std::memory_order_release);
        xfade_active_.store(false, std::memory_order_release);
    }

    void BeginTransition(int64_t crossfade_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!has_next_.load(std::memory_order_acquire) || !next_) return;

        if (crossfade_ms <= 0) {
            gapless_armed_.store(true, std::memory_order_release);
            xfade_active_.store(false, std::memory_order_release);
            if (!has_primary_.load(std::memory_order_acquire) || !primary_ ||
                primary_->Eos() ||
                (duration_ms_.load(std::memory_order_relaxed) > 0 &&
                 position_ms_.load(std::memory_order_relaxed) >=
                     duration_ms_.load(std::memory_order_relaxed) - 20)) {
                PromoteNextUnlocked();
            }
            return;
        }

        gapless_armed_.store(false, std::memory_order_release);
        const int rate = sample_rate_ > 0 ? sample_rate_ : 48000;
        int64_t frames = (crossfade_ms * rate) / 1000;
        if (frames < 1) frames = 1;
        xfade_total_frames_.store(frames, std::memory_order_release);
        xfade_pos_frames_.store(0, std::memory_order_release);
        next_->Start();
        xfade_active_.store(true, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
    }

    void CancelNext() {
        std::lock_guard<std::mutex> lock(mutex_);
        AbortTransitionUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        next_duration_ms_ = 0;
        ClearIncomingStemsUnlocked();
    }

    void Play() {
        ended_.store(false, std::memory_order_release);
        if (duration_ms_.load(std::memory_order_acquire) > 0 &&
            position_ms_.load(std::memory_order_acquire) >=
                duration_ms_.load(std::memory_order_acquire) &&
            !has_next_.load(std::memory_order_acquire)) {
            Seek(0);
        }
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (!EnsureStreamLocked()) return;
            if (StemCountUnlocked() > 0) {
                StartStemsUnlocked();
            } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
                primary_->Start();
            }
            if ((xfade_active_.load(std::memory_order_acquire) ||
                 variant_swap_active_.load(std::memory_order_acquire)) &&
                has_next_.load(std::memory_order_acquire) && next_) {
                next_->Start();
            }
            if (variant_swap_active_.load(std::memory_order_acquire)) {
                StartIncomingStemsUnlocked();
            }
            playing_.store(true, std::memory_order_release);
            if (stream_) stream_->requestStart();
        }
    }

    void Pause() {
        playing_.store(false, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (StemCountUnlocked() > 0) {
                const int64_t pos = StemPositionMsUnlocked();
                position_ms_.store(pos, std::memory_order_release);
                StopStemsUnlocked();
                SeekStemsUnlocked(pos);
            } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
                const int64_t pos = primary_->PositionMs();
                position_ms_.store(pos, std::memory_order_release);
                primary_->Stop();
                primary_->Seek(pos);
            }
            if (has_next_.load(std::memory_order_acquire) && next_ &&
                (xfade_active_.load(std::memory_order_acquire) ||
                 variant_swap_active_.load(std::memory_order_acquire))) {
                const int64_t npos = next_->PositionMs();
                next_->Stop();
                next_->Seek(npos);
            }
            if (variant_swap_active_.load(std::memory_order_acquire)) {
                const int n = IncomingStemCountUnlocked();
                for (int i = 0; i < n; ++i) {
                    if (!incoming_stem_lanes_[i]) continue;
                    const int64_t ipos = incoming_stem_lanes_[i]->PositionMs();
                    incoming_stem_lanes_[i]->Stop();
                    incoming_stem_lanes_[i]->Seek(ipos);
                }
            }
        }
        if (stream_) stream_->requestPause();
    }

    void Seek(int64_t position_ms) {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            AbortTransitionUnlocked();
            if (has_next_.load(std::memory_order_acquire) && next_) {
                next_->Stop();
                next_->Release();
                next_.reset();
                has_next_.store(false, std::memory_order_release);
                next_uri_.clear();
            }
            ClearIncomingStemsUnlocked();
        }
        const int64_t duration = duration_ms_.load(std::memory_order_acquire);
        const int64_t clamped = ClampMs(position_ms, duration);
        position_ms_.store(clamped, std::memory_order_release);
        ended_.store(duration > 0 && clamped >= duration, std::memory_order_release);
        if (StemCountUnlocked() > 0) {
            SeekStemsUnlocked(clamped);
        } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
            primary_->Seek(clamped);
        }
    }

    void Release() {
        std::lock_guard<std::mutex> lock(mutex_);
        playing_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        StopPrimaryUnlocked();
        ClearStemsUnlocked();
        ClearIncomingStemsUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        CloseStreamUnlocked();
        if (primary_) {
            primary_->Release();
            primary_.reset();
        }
        has_primary_.store(false, std::memory_order_release);
        prepared_uri_.clear();
        duration_ms_.store(0, std::memory_order_release);
        position_ms_.store(0, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        transition_complete_.store(false, std::memory_order_release);
        ClearLoopUnlocked();
    }

    int64_t PositionMs() const {
        if (stem_count_.load(std::memory_order_acquire) > 0 &&
            playing_.load(std::memory_order_acquire)) {
            return StemPositionMsUnlocked();
        }
        if (has_primary_.load(std::memory_order_acquire) && primary_ &&
            playing_.load(std::memory_order_acquire) &&
            !xfade_active_.load(std::memory_order_acquire)) {
            return primary_->PositionMs();
        }
        return position_ms_.load(std::memory_order_acquire);
    }

    int64_t DurationMs() const {
        return duration_ms_.load(std::memory_order_acquire);
    }

    bool IsPlaying() const { return playing_.load(std::memory_order_acquire); }
    bool Ended() const { return ended_.load(std::memory_order_acquire); }
    const char* PreparedUri() const { return prepared_uri_.c_str(); }
    bool HasNextPrepared() const { return has_next_.load(std::memory_order_acquire); }
    const char* NextUri() const { return next_uri_.c_str(); }
    bool TransitionComplete() const {
        return transition_complete_.load(std::memory_order_acquire);
    }
    void ClearTransitionComplete() {
        transition_complete_.store(false, std::memory_order_release);
    }

    void SetLoop(int64_t start_ms, int64_t end_ms) {
        if (end_ms <= start_ms) {
            ClearLoop();
            return;
        }
        loop_start_ms_.store(start_ms < 0 ? 0 : start_ms, std::memory_order_release);
        loop_end_ms_.store(end_ms, std::memory_order_release);
        wrap_captured_frames_.store(0, std::memory_order_release);
        loop_on_.store(true, std::memory_order_release);
    }

    void ClearLoop() {
        ClearLoopUnlocked();
    }

    int64_t LoopWrapCount() const {
        return loop_wrap_count_.load(std::memory_order_acquire);
    }

    void ClearLoopUnlocked() {
        loop_on_.store(false, std::memory_order_release);
        loop_start_ms_.store(0, std::memory_order_release);
        loop_end_ms_.store(0, std::memory_order_release);
        wrap_captured_frames_.store(0, std::memory_order_release);
        loop_wrap_count_.store(0, std::memory_order_release);
    }

    /**
     * §8.7: if this buffer crosses the loop end, equal-power mix the last 5 ms
     * with a captured copy of the loop start, then seek lanes to start+xfade.
     * Returns true when a wrap was committed (caller must not overwrite position).
     */
    bool ApplyLoopWrap(float* buf, int frames, int channels, int64_t buf_start_ms) {
        if (!loop_on_.load(std::memory_order_acquire) || !buf || frames <= 0 || channels <= 0) {
            return false;
        }
        const int64_t start_ms = loop_start_ms_.load(std::memory_order_acquire);
        const int64_t end_ms = loop_end_ms_.load(std::memory_order_acquire);
        if (end_ms <= start_ms) return false;
        const int rate = sample_rate_ > 0 ? sample_rate_ : 48000;
        const int64_t start_f = (start_ms * rate) / 1000;
        const int64_t end_f = (end_ms * rate) / 1000;
        const int64_t len_f = end_f - start_f;
        const int64_t xf = LoopXfadeFrames(rate, len_f);
        const int64_t pos_f = (buf_start_ms * rate) / 1000;

        const size_t need = static_cast<size_t>(xf > 0 ? xf : 0) * static_cast<size_t>(channels);
        const bool can_capture = need > 0 && wrap_buf_.size() >= need;

        int wrap_at = -1;
        for (int i = 0; i < frames; ++i) {
            const int64_t f = pos_f + i;
            if (can_capture && f >= start_f && f < start_f + xf) {
                const int64_t off = f - start_f;
                for (int c = 0; c < channels; ++c) {
                    const size_t src =
                        static_cast<size_t>(i) * static_cast<size_t>(channels) + static_cast<size_t>(c);
                    const size_t dst =
                        static_cast<size_t>(off) * static_cast<size_t>(channels) + static_cast<size_t>(c);
                    if (dst < wrap_buf_.size()) wrap_buf_[dst] = buf[src];
                }
                const int64_t captured = wrap_captured_frames_.load(std::memory_order_relaxed);
                if (off + 1 > captured) wrap_captured_frames_.store(off + 1, std::memory_order_relaxed);
            }
            if (f >= end_f) {
                wrap_at = i;
                break;
            }
            if (xf > 0 && f >= end_f - xf) {
                const int64_t xi = f - (end_f - xf);
                float g_out = 1.f;
                float g_in = 0.f;
                LoopXfadeGains(
                    static_cast<float>(xi) / static_cast<float>(xf), &g_out, &g_in);
                for (int c = 0; c < channels; ++c) {
                    const size_t idx =
                        static_cast<size_t>(i) * static_cast<size_t>(channels) + static_cast<size_t>(c);
                    float incoming = 0.f;
                    if (xi < wrap_captured_frames_.load(std::memory_order_relaxed)) {
                        const size_t in_idx =
                            static_cast<size_t>(xi) * static_cast<size_t>(channels) + static_cast<size_t>(c);
                        if (in_idx < wrap_buf_.size()) incoming = wrap_buf_[in_idx];
                    }
                    buf[idx] = buf[idx] * g_out + incoming * g_in;
                }
            }
        }

        if (wrap_at < 0) return false;

        const int64_t seek_ms = start_ms + (xf * 1000) / rate;
        if (stem_count_.load(std::memory_order_relaxed) > 0) {
            SeekStemsUnlocked(seek_ms);
        } else if (has_primary_.load(std::memory_order_relaxed) && primary_) {
            primary_->Seek(seek_ms);
        }
        position_ms_.store(seek_ms, std::memory_order_release);
        loop_wrap_count_.fetch_add(1, std::memory_order_acq_rel);
        if (wrap_at < frames) {
            std::memset(
                buf + static_cast<size_t>(wrap_at) * static_cast<size_t>(channels),
                0,
                static_cast<size_t>(frames - wrap_at) * static_cast<size_t>(channels) * sizeof(float));
        }
        return true;
    }

    bool EnsureStream() {
        std::lock_guard<std::mutex> lock(mutex_);
        return EnsureStreamLocked();
    }

    void CloseStream() {
        std::lock_guard<std::mutex> lock(mutex_);
        CloseStreamUnlocked();
    }

    void RebuildStream(int sample_rate_override_hz, bool resume_playing, int64_t resume_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        const bool was_playing = playing_.load(std::memory_order_acquire) || resume_playing;
        int64_t pos = resume_position_ms;
        if (StemCountUnlocked() > 0) {
            pos = StemPositionMsUnlocked();
        } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
            pos = primary_->PositionMs();
        }
        playing_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        // Keep next/stem lanes but stop workers while the stream is down.
        StopPrimaryUnlocked();
        StopStemsUnlocked();
        if (next_) next_->Stop();
        {
            const int n = IncomingStemCountUnlocked();
            for (int i = 0; i < n; ++i) {
                if (incoming_stem_lanes_[i]) incoming_stem_lanes_[i]->Stop();
            }
        }
        CloseStreamUnlocked();

        if (sample_rate_override_hz > 0) {
            desired_sample_rate_ = sample_rate_override_hz;
        } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
            const int src = primary_->SourceSampleRate();
            if (src > 0) desired_sample_rate_ = src;
        }

        if (!EnsureStreamLocked()) {
            return;
        }
        if (StemCountUnlocked() > 0) {
            for (int i = 0; i < StemCountUnlocked(); ++i) {
                if (stem_lanes_[i]) stem_lanes_[i]->SetOutputRate(sample_rate_);
            }
            SeekStemsUnlocked(pos);
            position_ms_.store(pos, std::memory_order_release);
        } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
            primary_->SetOutputRate(sample_rate_);
            primary_->Seek(pos);
            position_ms_.store(pos, std::memory_order_release);
        }
        if (has_next_.load(std::memory_order_acquire) && next_) {
            next_->SetOutputRate(sample_rate_);
        }
        ended_.store(false, std::memory_order_release);
        if (was_playing) {
            if (StemCountUnlocked() > 0) {
                StartStemsUnlocked();
                playing_.store(true, std::memory_order_release);
                if (stream_) stream_->requestStart();
            } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
                primary_->Start();
                playing_.store(true, std::memory_order_release);
                if (stream_) stream_->requestStart();
            }
        }
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* /*stream*/,
        void* audioData,
        int32_t numFrames) override {
        auto* out = static_cast<float*>(audioData);
        const int channels = channel_count_;
        const size_t samples = static_cast<size_t>(numFrames) * static_cast<size_t>(channels);

        // Source frames may exceed out frames when tempo > 1× (§8.5).
        const int srcFrames = DspSourceFramesFor(numFrames);
        const size_t srcSamples =
            static_cast<size_t>(std::max(srcFrames, numFrames)) * static_cast<size_t>(channels);
        if (scratch_a_.size() < srcSamples) {
            scratch_a_.assign(srcSamples * 2, 0.f);
            scratch_b_.assign(srcSamples * 2, 0.f);
        }

        const bool playing = playing_.load(std::memory_order_acquire);
        const bool xfade = xfade_active_.load(std::memory_order_acquire);
        const bool vswap = variant_swap_active_.load(std::memory_order_acquire);
        const bool has_p = has_primary_.load(std::memory_order_acquire);
        const bool has_n = has_next_.load(std::memory_order_acquire);
        const int stems = stem_count_.load(std::memory_order_acquire);
        const int incoming = incoming_stem_count_.load(std::memory_order_acquire);

        if (!playing) {
            std::memset(out, 0, samples * sizeof(float));
            return oboe::DataCallbackResult::Continue;
        }

        if (DspCountInActive()) {
            std::memset(scratch_a_.data(), 0, samples * sizeof(float));
            DspProcessBus(scratch_a_.data(), numFrames, out, numFrames, channels);
            return oboe::DataCallbackResult::Continue;
        }

        const int64_t buf_start_ms = position_ms_.load(std::memory_order_relaxed);
        DspSetSourceTimeMs(buf_start_ms);

        if (vswap) {
            const size_t mixSamples = static_cast<size_t>(numFrames) * static_cast<size_t>(channels);
            if (scratch_c_.size() < mixSamples) {
                scratch_c_.assign(mixSamples * 2, 0.f);
            }
            if (stems > 0) {
                MixLaneArray(stem_lanes_, stem_gains_, stems, scratch_a_.data(), numFrames, channels);
            } else if (has_p && primary_) {
                primary_->PullInterleaved(scratch_a_.data(), numFrames, channels);
            } else {
                std::memset(scratch_a_.data(), 0, mixSamples * sizeof(float));
            }
            if (incoming > 0) {
                MixLaneArray(incoming_stem_lanes_, incoming_stem_gains_, incoming,
                             scratch_c_.data(), numFrames, channels);
            } else if (has_n && next_) {
                next_->PullInterleaved(scratch_c_.data(), numFrames, channels);
            } else {
                std::memset(scratch_c_.data(), 0, mixSamples * sizeof(float));
            }

            int64_t pos = xfade_pos_frames_.load(std::memory_order_relaxed);
            const int64_t total = xfade_total_frames_.load(std::memory_order_relaxed);
            for (int i = 0; i < numFrames; ++i) {
                float t = 1.f;
                if (total > 0) {
                    t = static_cast<float>(pos) / static_cast<float>(total);
                    if (t < 0.f) t = 0.f;
                    if (t > 1.f) t = 1.f;
                }
                const float g_out = std::cos(t * (kPi * 0.5f));
                const float g_in = std::sin(t * (kPi * 0.5f));
                for (int c = 0; c < channels; ++c) {
                    const size_t idx = static_cast<size_t>(i) * channels + static_cast<size_t>(c);
                    scratch_a_[idx] = scratch_a_[idx] * g_out + scratch_c_[idx] * g_in;
                }
                ++pos;
            }
            xfade_pos_frames_.store(pos, std::memory_order_relaxed);
            DspProcessBus(scratch_a_.data(), numFrames, out, numFrames, channels);
            if (stems > 0) {
                position_ms_.store(StemPositionMsUnlocked(), std::memory_order_release);
            } else if (has_p && primary_) {
                position_ms_.store(primary_->PositionMs(), std::memory_order_release);
            }
            if (pos >= total) {
                std::lock_guard<std::mutex> lock(mutex_);
                if (variant_swap_active_.load(std::memory_order_relaxed)) {
                    PromoteVariantUnlocked();
                }
            }
        } else if (stems > 0) {
            MixStemLanes(scratch_a_.data(), srcFrames, channels);
            const bool wrapped = ApplyLoopWrap(scratch_a_.data(), srcFrames, channels, buf_start_ms);
            DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
            if (!wrapped) {
                const int64_t pos = StemPositionMsUnlocked();
                position_ms_.store(pos, std::memory_order_release);
                const int64_t duration = duration_ms_.load(std::memory_order_acquire);
                if (duration > 0 && pos >= duration) {
                    position_ms_.store(duration, std::memory_order_release);
                    playing_.store(false, std::memory_order_release);
                    ended_.store(true, std::memory_order_release);
                }
            }
        } else if (xfade && has_p && has_n && primary_ && next_) {
            // Crossfade stays 1:1 (transition at current tempo); both lanes same rate.
            primary_->PullInterleaved(scratch_a_.data(), numFrames, channels);
            next_->PullInterleaved(scratch_b_.data(), numFrames, channels);

            int64_t pos = xfade_pos_frames_.load(std::memory_order_relaxed);
            const int64_t total = xfade_total_frames_.load(std::memory_order_relaxed);
            for (int i = 0; i < numFrames; ++i) {
                float t = 1.f;
                if (total > 0) {
                    t = static_cast<float>(pos) / static_cast<float>(total);
                    if (t < 0.f) t = 0.f;
                    if (t > 1.f) t = 1.f;
                }
                const float g_out = std::cos(t * (kPi * 0.5f));
                const float g_in = std::sin(t * (kPi * 0.5f));
                for (int c = 0; c < channels; ++c) {
                    const size_t idx = static_cast<size_t>(i) * channels + static_cast<size_t>(c);
                    scratch_a_[idx] = scratch_a_[idx] * g_out + scratch_b_[idx] * g_in;
                }
                ++pos;
            }
            xfade_pos_frames_.store(pos, std::memory_order_relaxed);
            DspProcessBus(scratch_a_.data(), numFrames, out, numFrames, channels);
            position_ms_.store(primary_->PositionMs(), std::memory_order_release);

            if (pos >= total) {
                std::lock_guard<std::mutex> lock(mutex_);
                if (xfade_active_.load(std::memory_order_relaxed)) {
                    PromoteNextUnlocked();
                }
            }
        } else if (has_p && primary_) {
            primary_->PullInterleaved(scratch_a_.data(), srcFrames, channels);
            const bool wrapped = ApplyLoopWrap(scratch_a_.data(), srcFrames, channels, buf_start_ms);
            DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
            if (wrapped) {
                return oboe::DataCallbackResult::Continue;
            }
            // Source-time position from decode consumption (§8.5 honesty).
            position_ms_.store(primary_->PositionMs(), std::memory_order_release);

            const int64_t duration = duration_ms_.load(std::memory_order_acquire);
            const int64_t pos = position_ms_.load(std::memory_order_relaxed);
            const bool past_end = duration > 0 && pos >= duration;
            const bool drained = primary_->Eos() && (duration <= 0 || pos >= duration - 50);

            if (past_end || drained) {
                if (gapless_armed_.load(std::memory_order_acquire) &&
                    has_next_.load(std::memory_order_acquire)) {
                    std::lock_guard<std::mutex> lock(mutex_);
                    PromoteNextUnlocked();
                } else {
                    if (duration > 0) position_ms_.store(duration, std::memory_order_release);
                    playing_.store(false, std::memory_order_release);
                    ended_.store(true, std::memory_order_release);
                }
            }
        } else {
            std::memset(scratch_a_.data(), 0, srcSamples * sizeof(float));
            // Silence clock advances in source time using tempo ratio.
            int64_t pos = position_ms_.load(std::memory_order_relaxed);
            pos += (static_cast<int64_t>(srcFrames) * 1000) / sample_rate_;
            position_ms_.store(pos, std::memory_order_release);
            DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
            const int64_t duration = duration_ms_.load(std::memory_order_acquire);
            if (duration > 0 && pos >= duration) {
                playing_.store(false, std::memory_order_release);
                ended_.store(true, std::memory_order_release);
            }
        }

        return oboe::DataCallbackResult::Continue;
    }

    int StemCount() const { return StemCountUnlocked(); }
    int IncomingStemCount() const { return IncomingStemCountUnlocked(); }

private:
    static int64_t ClampMs(int64_t ms, int64_t duration) {
        if (ms < 0) return 0;
        if (duration > 0 && ms > duration) return duration;
        return ms;
    }

    void AbortTransitionUnlocked() {
        xfade_active_.store(false, std::memory_order_release);
        variant_swap_active_.store(false, std::memory_order_release);
        gapless_armed_.store(false, std::memory_order_release);
        xfade_pos_frames_.store(0, std::memory_order_release);
        xfade_total_frames_.store(0, std::memory_order_release);
    }

    void StopPrimaryUnlocked() {
        if (primary_) primary_->Stop();
    }

    static constexpr int kMaxStemLanes = 16;

    int StemCountUnlocked() const {
        const int n = stem_count_.load(std::memory_order_acquire);
        return n < 0 ? 0 : (n > kMaxStemLanes ? kMaxStemLanes : n);
    }

    int64_t StemPositionMsUnlocked() const {
        int64_t pos = 0;
        const int n = StemCountUnlocked();
        for (int i = 0; i < n; ++i) {
            if (stem_lanes_[i]) {
                pos = std::max(pos, stem_lanes_[i]->PositionMs());
            }
        }
        return pos;
    }

    void StartStemsUnlocked() {
        const int n = StemCountUnlocked();
        for (int i = 0; i < n; ++i) {
            if (stem_lanes_[i]) stem_lanes_[i]->Start();
        }
    }

    void StopStemsUnlocked() {
        const int n = StemCountUnlocked();
        for (int i = 0; i < n; ++i) {
            if (stem_lanes_[i]) stem_lanes_[i]->Stop();
        }
    }

    void SeekStemsUnlocked(int64_t position_ms) {
        const int n = StemCountUnlocked();
        for (int i = 0; i < n; ++i) {
            if (stem_lanes_[i]) stem_lanes_[i]->Seek(position_ms);
        }
    }

    void ClearStemsUnlocked() {
        stem_count_.store(0, std::memory_order_release);
        for (int i = 0; i < kMaxStemLanes; ++i) {
            if (stem_lanes_[i]) {
                stem_lanes_[i]->Stop();
                stem_lanes_[i]->Release();
                stem_lanes_[i].reset();
            }
            stem_gains_[i].store(1.f, std::memory_order_relaxed);
        }
    }

    void MixStemLanes(float* mix, int frames, int channels) {
        MixLaneArray(stem_lanes_, stem_gains_, StemCountUnlocked(), mix, frames, channels);
    }

    void MixLaneArray(
        std::unique_ptr<DecodeLane>* lanes,
        std::atomic<float>* gains,
        int count,
        float* mix,
        int frames,
        int channels) {
        const size_t samples = static_cast<size_t>(std::max(frames, 0)) *
                               static_cast<size_t>(std::max(channels, 0));
        if (samples == 0) return;
        std::memset(mix, 0, samples * sizeof(float));
        if (scratch_lane_.size() < samples) {
            scratch_lane_.assign(samples * 2, 0.f);
        }
        const int n = count < 0 ? 0 : (count > kMaxStemLanes ? kMaxStemLanes : count);
        for (int i = 0; i < n; ++i) {
            DecodeLane* lane = lanes[i].get();
            if (!lane) continue;
            lane->PullInterleaved(scratch_lane_.data(), frames, channels);
            const float g = gains[i].load(std::memory_order_relaxed);
            if (g == 0.f) continue;
            if (g == 1.f) {
                for (size_t s = 0; s < samples; ++s) {
                    mix[s] += scratch_lane_[s];
                }
            } else {
                for (size_t s = 0; s < samples; ++s) {
                    mix[s] += scratch_lane_[s] * g;
                }
            }
        }
    }

    int IncomingStemCountUnlocked() const {
        const int n = incoming_stem_count_.load(std::memory_order_acquire);
        return n < 0 ? 0 : (n > kMaxStemLanes ? kMaxStemLanes : n);
    }

    void StartIncomingStemsUnlocked() {
        const int n = IncomingStemCountUnlocked();
        for (int i = 0; i < n; ++i) {
            if (incoming_stem_lanes_[i]) incoming_stem_lanes_[i]->Start();
        }
    }

    void ClearIncomingStemsUnlocked() {
        incoming_stem_count_.store(0, std::memory_order_release);
        incoming_logical_uri_.clear();
        incoming_duration_ms_ = 0;
        for (int i = 0; i < kMaxStemLanes; ++i) {
            if (incoming_stem_lanes_[i]) {
                incoming_stem_lanes_[i]->Stop();
                incoming_stem_lanes_[i]->Release();
                incoming_stem_lanes_[i].reset();
            }
            incoming_stem_gains_[i].store(1.f, std::memory_order_relaxed);
        }
    }

    void ApplyGains(std::atomic<float>* dest, const float* linear_gains, int count, int lane_count) {
        const int n = lane_count < 0 ? 0 : lane_count;
        const int apply = count < n ? count : n;
        for (int i = 0; i < apply; ++i) {
            float g = linear_gains ? linear_gains[i] : 1.f;
            if (g < 0.f) g = 0.f;
            if (g > 8.f) g = 8.f;
            dest[i].store(g, std::memory_order_relaxed);
        }
    }

    void PrepareStems(
        const int* fds,
        const char* const* uris,
        const int64_t* durations_ms,
        int count,
        int64_t start_position_ms,
        const char* logical_uri) {
        std::lock_guard<std::mutex> lock(mutex_);
        AbortTransitionUnlocked();
        StopPrimaryUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        next_duration_ms_ = 0;
        ClearStemsUnlocked();
        ClearIncomingStemsUnlocked();
        if (primary_) {
            primary_->Release();
            primary_.reset();
        }
        has_primary_.store(false, std::memory_order_release);

        prepared_uri_ = logical_uri ? logical_uri : "";
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        transition_complete_.store(false, std::memory_order_release);

        const int n = count < 0 ? 0 : (count > kMaxStemLanes ? kMaxStemLanes : count);
        int64_t max_dur = 0;
        int first_rate = 0;
        for (int i = 0; i < n; ++i) {
            const int fd = fds ? fds[i] : -1;
            if (fd < 0) continue;
            const char* uri = (uris && uris[i]) ? uris[i] : "";
            const int64_t dur = durations_ms ? durations_ms[i] : 0;
            stem_lanes_[i] = std::make_unique<DecodeLane>();
            stem_lanes_[i]->Open(fd, uri, dur, start_position_ms);
            stem_gains_[i].store(1.f, std::memory_order_relaxed);
            int64_t lane_dur = stem_lanes_[i]->DurationMs();
            if (lane_dur <= 0) lane_dur = dur;
            if (lane_dur > max_dur) max_dur = lane_dur;
            if (first_rate <= 0) {
                first_rate = stem_lanes_[i]->SourceSampleRate();
            }
        }
        // Close unused fds beyond the cap so we don't leak.
        if (fds && count > n) {
            for (int i = n; i < count; ++i) {
                if (fds[i] >= 0) ::close(fds[i]);
            }
        }
        duration_ms_.store(max_dur < 0 ? 0 : max_dur, std::memory_order_release);
        stem_count_.store(n, std::memory_order_release);

        if (first_rate > 0) desired_sample_rate_ = first_rate;
        if (stream_ && stream_->getSampleRate() != desired_sample_rate_) {
            CloseStreamUnlocked();
        }
        if (sample_rate_ > 0) {
            for (int i = 0; i < n; ++i) {
                if (stem_lanes_[i]) stem_lanes_[i]->SetOutputRate(sample_rate_);
            }
        }

        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
    }

    void SetStemGains(const float* linear_gains, int count) {
        ApplyGains(stem_gains_, linear_gains, count, StemCountUnlocked());
        ApplyGains(incoming_stem_gains_, linear_gains, count, IncomingStemCountUnlocked());
    }

    void PrepareIncomingStems(
        const int* fds,
        const char* const* uris,
        const int64_t* durations_ms,
        int count,
        int64_t start_position_ms,
        const char* logical_uri) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (variant_swap_active_.load(std::memory_order_acquire) ||
            xfade_active_.load(std::memory_order_acquire)) {
            if (fds && count > 0) {
                for (int i = 0; i < count; ++i) {
                    if (fds[i] >= 0) ::close(fds[i]);
                }
            }
            return;
        }
        ClearIncomingStemsUnlocked();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        next_duration_ms_ = 0;

        incoming_logical_uri_ = logical_uri ? logical_uri : "";
        const int n = count < 0 ? 0 : (count > kMaxStemLanes ? kMaxStemLanes : count);
        int64_t max_dur = 0;
        for (int i = 0; i < n; ++i) {
            const int fd = fds ? fds[i] : -1;
            if (fd < 0) continue;
            const char* uri = (uris && uris[i]) ? uris[i] : "";
            const int64_t dur = durations_ms ? durations_ms[i] : 0;
            incoming_stem_lanes_[i] = std::make_unique<DecodeLane>();
            incoming_stem_lanes_[i]->Open(fd, uri, dur, start_position_ms);
            incoming_stem_gains_[i].store(1.f, std::memory_order_relaxed);
            int64_t lane_dur = incoming_stem_lanes_[i]->DurationMs();
            if (lane_dur <= 0) lane_dur = dur;
            if (lane_dur > max_dur) max_dur = lane_dur;
            if (sample_rate_ > 0) {
                incoming_stem_lanes_[i]->SetOutputRate(sample_rate_);
            } else if (desired_sample_rate_ > 0) {
                incoming_stem_lanes_[i]->SetOutputRate(desired_sample_rate_);
            }
        }
        if (fds && count > n) {
            for (int i = n; i < count; ++i) {
                if (fds[i] >= 0) ::close(fds[i]);
            }
        }
        incoming_duration_ms_ = max_dur < 0 ? 0 : max_dur;
        incoming_stem_count_.store(n, std::memory_order_release);
        has_next_.store(n > 0, std::memory_order_release);
        next_uri_ = incoming_logical_uri_;
    }

    void BeginVariantSwap(int64_t crossfade_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        const bool in_stems = IncomingStemCountUnlocked() > 0;
        const bool in_file = has_next_.load(std::memory_order_acquire) && next_;
        if (!in_stems && !in_file) return;

        if (crossfade_ms <= 0) {
            PromoteVariantUnlocked();
            return;
        }
        if (!EnsureStreamLocked()) {
            PromoteVariantUnlocked();
            return;
        }
        const int rate = sample_rate_ > 0 ? sample_rate_ : 48000;
        int64_t frames = (crossfade_ms * rate) / 1000;
        if (frames < 1) frames = 1;
        xfade_total_frames_.store(frames, std::memory_order_release);
        xfade_pos_frames_.store(0, std::memory_order_release);
        if (in_stems) {
            StartIncomingStemsUnlocked();
        } else if (next_) {
            next_->Start();
        }
        variant_swap_active_.store(true, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        if (playing_.load(std::memory_order_acquire) && stream_) {
            stream_->requestStart();
        }
    }

    void PromoteVariantUnlocked() {
        if (IncomingStemCountUnlocked() > 0) {
            StopPrimaryUnlocked();
            if (primary_) {
                primary_->Release();
                primary_.reset();
            }
            has_primary_.store(false, std::memory_order_release);
            ClearStemsUnlocked();
            const int n = IncomingStemCountUnlocked();
            for (int i = 0; i < n; ++i) {
                stem_lanes_[i] = std::move(incoming_stem_lanes_[i]);
                stem_gains_[i].store(
                    incoming_stem_gains_[i].load(std::memory_order_relaxed),
                    std::memory_order_relaxed);
                incoming_stem_gains_[i].store(1.f, std::memory_order_relaxed);
            }
            stem_count_.store(n, std::memory_order_release);
            incoming_stem_count_.store(0, std::memory_order_release);
            prepared_uri_ = incoming_logical_uri_;
            incoming_logical_uri_.clear();
            duration_ms_.store(incoming_duration_ms_, std::memory_order_release);
            incoming_duration_ms_ = 0;
            has_next_.store(false, std::memory_order_release);
            next_uri_.clear();
            if (playing_.load(std::memory_order_relaxed)) {
                StartStemsUnlocked();
            }
            position_ms_.store(StemPositionMsUnlocked(), std::memory_order_release);
        } else if (next_) {
            ClearStemsUnlocked();
            if (primary_) {
                primary_->Stop();
                primary_->Release();
                primary_.reset();
            }
            primary_ = std::move(next_);
            prepared_uri_ = next_uri_;
            next_uri_.clear();
            duration_ms_.store(next_duration_ms_, std::memory_order_release);
            next_duration_ms_ = 0;
            has_primary_.store(true, std::memory_order_release);
            has_next_.store(false, std::memory_order_release);
            if (sample_rate_ > 0) {
                primary_->SetOutputRate(sample_rate_);
            }
            if (playing_.load(std::memory_order_relaxed)) {
                primary_->Start();
            }
            position_ms_.store(primary_->PositionMs(), std::memory_order_release);
        }
        ended_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        // Queue stays put — do not raise transition_complete_.
    }

    void PromoteNextUnlocked() {
        if (!next_) return;
        if (primary_) {
            primary_->Stop();
            primary_->Release();
            primary_.reset();
        }
        primary_ = std::move(next_);
        prepared_uri_ = next_uri_;
        next_uri_.clear();
        duration_ms_.store(next_duration_ms_, std::memory_order_release);
        next_duration_ms_ = 0;
        has_primary_.store(true, std::memory_order_release);
        has_next_.store(false, std::memory_order_release);

        if (sample_rate_ > 0) {
            primary_->SetOutputRate(sample_rate_);
        }
        if (playing_.load(std::memory_order_relaxed)) {
            primary_->Start();
        }
        position_ms_.store(primary_->PositionMs(), std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        transition_complete_.store(true, std::memory_order_release);
    }

    bool EnsureStreamLocked() {
        if (stream_) return true;

        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(kChannelCount)
            ->setSampleRate(desired_sample_rate_)
            ->setDataCallback(this);

        oboe::Result result = builder.openStream(stream_);
        if (result != oboe::Result::OK) {
            stream_.reset();
            return false;
        }
        sample_rate_ = stream_->getSampleRate() > 0 ? stream_->getSampleRate() : desired_sample_rate_;
        channel_count_ = stream_->getChannelCount() > 0 ? stream_->getChannelCount() : kChannelCount;
        if (has_primary_.load(std::memory_order_relaxed) && primary_) {
            primary_->SetOutputRate(sample_rate_);
        }
        if (has_next_.load(std::memory_order_relaxed) && next_) {
            next_->SetOutputRate(sample_rate_);
        }
        for (int i = 0; i < StemCountUnlocked(); ++i) {
            if (stem_lanes_[i]) stem_lanes_[i]->SetOutputRate(sample_rate_);
        }
        for (int i = 0; i < IncomingStemCountUnlocked(); ++i) {
            if (incoming_stem_lanes_[i]) incoming_stem_lanes_[i]->SetOutputRate(sample_rate_);
        }
        DspSetSampleRate(sample_rate_);
        const size_t pre = static_cast<size_t>(sample_rate_ / 50) * static_cast<size_t>(channel_count_);
        scratch_a_.assign(pre * 4, 0.0f);
        scratch_b_.assign(pre * 4, 0.0f);
        scratch_c_.assign(pre * 4, 0.0f);
        scratch_lane_.assign(pre * 4, 0.0f);
        return true;
    }

    void CloseStreamUnlocked() {
        if (stream_) {
            stream_->stop();
            stream_->close();
            stream_.reset();
        }
    }

    static constexpr int32_t kChannelCount = 2;

    mutable std::mutex mutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::unique_ptr<DecodeLane> primary_;
    std::unique_ptr<DecodeLane> next_;
    std::unique_ptr<DecodeLane> stem_lanes_[kMaxStemLanes];
    std::atomic<float> stem_gains_[kMaxStemLanes];
    std::atomic<int> stem_count_{0};
    std::unique_ptr<DecodeLane> incoming_stem_lanes_[kMaxStemLanes];
    std::atomic<float> incoming_stem_gains_[kMaxStemLanes];
    std::atomic<int> incoming_stem_count_{0};
    std::string incoming_logical_uri_;
    int64_t incoming_duration_ms_ = 0;
    std::string prepared_uri_;
    std::string next_uri_;
    int64_t next_duration_ms_ = 0;

    std::atomic<int64_t> duration_ms_{0};
    std::atomic<int64_t> position_ms_{0};
    std::atomic<bool> playing_{false};
    std::atomic<bool> ended_{false};
    std::atomic<bool> has_primary_{false};
    std::atomic<bool> has_next_{false};
    std::atomic<bool> gapless_armed_{false};
    std::atomic<bool> xfade_active_{false};
    std::atomic<bool> variant_swap_active_{false};
    std::atomic<int64_t> xfade_total_frames_{0};
    std::atomic<int64_t> xfade_pos_frames_{0};
    std::atomic<bool> transition_complete_{false};

    std::atomic<bool> loop_on_{false};
    std::atomic<int64_t> loop_start_ms_{0};
    std::atomic<int64_t> loop_end_ms_{0};
    std::atomic<int64_t> loop_wrap_count_{0};
    std::atomic<int64_t> wrap_captured_frames_{0};
    // Pre-sized so the realtime callback never allocates (5 ms × 96 kHz stereo + pad).
    std::vector<float> wrap_buf_ = std::vector<float>(2048, 0.f);

    int32_t sample_rate_ = 48000;
    int32_t desired_sample_rate_ = 48000;
    int32_t channel_count_ = kChannelCount;
    std::vector<float> scratch_a_;
    std::vector<float> scratch_b_;
    std::vector<float> scratch_c_;
    std::vector<float> scratch_lane_;
};

// --- Engine facade ------------------------------------------------------------

Engine& Engine::Instance() {
    static Engine engine;
    return engine;
}

Engine::Impl& Engine::impl() {
    if (!impl_) impl_ = new Impl();
    return *impl_;
}

Engine::~Engine() {
    delete impl_;
    impl_ = nullptr;
}

void Engine::Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    impl().Prepare(uri, duration_ms, start_position_ms);
}

void Engine::PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    impl().PrepareFd(fd, uri, duration_ms, start_position_ms);
}

void Engine::PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    impl().PrepareNextFd(fd, uri, duration_ms, start_position_ms);
}

void Engine::BeginTransition(int64_t crossfade_ms) {
    impl().BeginTransition(crossfade_ms);
}

void Engine::CancelNext() {
    impl().CancelNext();
}

void Engine::Play() { impl().Play(); }
void Engine::Pause() { impl().Pause(); }
void Engine::Seek(int64_t position_ms) { impl().Seek(position_ms); }
void Engine::Release() { impl().Release(); }

int64_t Engine::PositionMs() const {
    return const_cast<Engine*>(this)->impl().PositionMs();
}
int64_t Engine::DurationMs() const {
    return const_cast<Engine*>(this)->impl().DurationMs();
}
bool Engine::IsPlaying() const {
    return const_cast<Engine*>(this)->impl().IsPlaying();
}
bool Engine::Ended() const {
    return const_cast<Engine*>(this)->impl().Ended();
}
const char* Engine::PreparedUri() const {
    return const_cast<Engine*>(this)->impl().PreparedUri();
}
bool Engine::HasNextPrepared() const {
    return const_cast<Engine*>(this)->impl().HasNextPrepared();
}
const char* Engine::NextUri() const {
    return const_cast<Engine*>(this)->impl().NextUri();
}
bool Engine::TransitionComplete() const {
    return const_cast<Engine*>(this)->impl().TransitionComplete();
}
void Engine::ClearTransitionComplete() {
    impl().ClearTransitionComplete();
}
bool Engine::EnsureStream() { return impl().EnsureStream(); }
void Engine::CloseStream() { impl().CloseStream(); }

void Engine::RebuildStream(int sample_rate_override_hz, bool resume_playing, int64_t resume_position_ms) {
    impl().RebuildStream(sample_rate_override_hz, resume_playing, resume_position_ms);
}

void Engine::PrepareStems(
    const int* fds,
    const char* const* uris,
    const int64_t* durations_ms,
    int count,
    int64_t start_position_ms,
    const char* logical_uri) {
    impl().PrepareStems(fds, uris, durations_ms, count, start_position_ms, logical_uri);
}

void Engine::PrepareIncomingStems(
    const int* fds,
    const char* const* uris,
    const int64_t* durations_ms,
    int count,
    int64_t start_position_ms,
    const char* logical_uri) {
    impl().PrepareIncomingStems(fds, uris, durations_ms, count, start_position_ms, logical_uri);
}

void Engine::BeginVariantSwap(int64_t crossfade_ms) {
    impl().BeginVariantSwap(crossfade_ms);
}

void Engine::SetStemGains(const float* linear_gains, int count) {
    impl().SetStemGains(linear_gains, count);
}

int Engine::StemCount() const {
    return const_cast<Engine*>(this)->impl().StemCount();
}

int Engine::IncomingStemCount() const {
    return const_cast<Engine*>(this)->impl().IncomingStemCount();
}

void Engine::SetLoop(int64_t start_ms, int64_t end_ms) {
    impl().SetLoop(start_ms, end_ms);
}

void Engine::ClearLoop() {
    impl().ClearLoop();
}

int64_t Engine::LoopWrapCount() const {
    return const_cast<Engine*>(this)->impl().LoopWrapCount();
}

}  // namespace trackforge
