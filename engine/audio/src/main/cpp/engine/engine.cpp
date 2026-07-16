#include "trackforge_engine.h"
#include "decode_lane.h"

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
    return "0.8.0-m1-stretch";
}

// --- Engine::Impl -------------------------------------------------------------

class Engine::Impl : public oboe::AudioStreamDataCallback {
public:
    Impl() = default;

    ~Impl() {
        CloseStream();
        if (primary_) primary_->Release();
        if (next_) next_->Release();
    }

    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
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
    }

    void PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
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
    }

    void PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (xfade_active_.load(std::memory_order_acquire)) {
            ::close(fd);
            return;
        }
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
            if (has_primary_.load(std::memory_order_acquire) && primary_) {
                primary_->Start();
            }
            if (xfade_active_.load(std::memory_order_acquire) &&
                has_next_.load(std::memory_order_acquire) && next_) {
                next_->Start();
            }
            playing_.store(true, std::memory_order_release);
            if (stream_) stream_->requestStart();
        }
    }

    void Pause() {
        playing_.store(false, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (has_primary_.load(std::memory_order_acquire) && primary_) {
                const int64_t pos = primary_->PositionMs();
                position_ms_.store(pos, std::memory_order_release);
                primary_->Stop();
                primary_->Seek(pos);
            }
            if (has_next_.load(std::memory_order_acquire) && next_ &&
                xfade_active_.load(std::memory_order_acquire)) {
                const int64_t npos = next_->PositionMs();
                next_->Stop();
                next_->Seek(npos);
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
        }
        const int64_t duration = duration_ms_.load(std::memory_order_acquire);
        const int64_t clamped = ClampMs(position_ms, duration);
        position_ms_.store(clamped, std::memory_order_release);
        ended_.store(duration > 0 && clamped >= duration, std::memory_order_release);
        if (has_primary_.load(std::memory_order_acquire) && primary_) {
            primary_->Seek(clamped);
        }
    }

    void Release() {
        std::lock_guard<std::mutex> lock(mutex_);
        playing_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        StopPrimaryUnlocked();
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
    }

    int64_t PositionMs() const {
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
        if (has_primary_.load(std::memory_order_acquire) && primary_) {
            pos = primary_->PositionMs();
        }
        playing_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        // Keep next lane but stop workers while the stream is down.
        StopPrimaryUnlocked();
        if (next_) next_->Stop();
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
        if (has_primary_.load(std::memory_order_acquire) && primary_) {
            primary_->SetOutputRate(sample_rate_);
            primary_->Seek(pos);
            position_ms_.store(pos, std::memory_order_release);
        }
        if (has_next_.load(std::memory_order_acquire) && next_) {
            next_->SetOutputRate(sample_rate_);
        }
        ended_.store(false, std::memory_order_release);
        if (was_playing && has_primary_.load(std::memory_order_acquire) && primary_) {
            primary_->Start();
            playing_.store(true, std::memory_order_release);
            if (stream_) stream_->requestStart();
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
        const bool has_p = has_primary_.load(std::memory_order_acquire);
        const bool has_n = has_next_.load(std::memory_order_acquire);

        if (!playing) {
            std::memset(out, 0, samples * sizeof(float));
            return oboe::DataCallbackResult::Continue;
        }

        if (xfade && has_p && has_n && primary_ && next_) {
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
            DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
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

private:
    static int64_t ClampMs(int64_t ms, int64_t duration) {
        if (ms < 0) return 0;
        if (duration > 0 && ms > duration) return duration;
        return ms;
    }

    void AbortTransitionUnlocked() {
        xfade_active_.store(false, std::memory_order_release);
        gapless_armed_.store(false, std::memory_order_release);
        xfade_pos_frames_.store(0, std::memory_order_release);
        xfade_total_frames_.store(0, std::memory_order_release);
    }

    void StopPrimaryUnlocked() {
        if (primary_) primary_->Stop();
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
        DspSetSampleRate(sample_rate_);
        const size_t pre = static_cast<size_t>(sample_rate_ / 50) * static_cast<size_t>(channel_count_);
        scratch_a_.assign(pre * 4, 0.0f);
        scratch_b_.assign(pre * 4, 0.0f);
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
    std::atomic<int64_t> xfade_total_frames_{0};
    std::atomic<int64_t> xfade_pos_frames_{0};
    std::atomic<bool> transition_complete_{false};

    int32_t sample_rate_ = 48000;
    int32_t desired_sample_rate_ = 48000;
    int32_t channel_count_ = kChannelCount;
    std::vector<float> scratch_a_;
    std::vector<float> scratch_b_;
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

}  // namespace trackforge
