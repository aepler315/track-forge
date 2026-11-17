#include "trackforge_engine.h"
#include "decode_lane.h"
#include "loop_xfade.h"
#include "output_policy.h"
#include "realtime_handoff.h"
#include "transport_events.h"
#include <thread>
#include <chrono>

#include <oboe/Oboe.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <ctime>
#include <memory>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

#if defined(__ANDROID__)
#include <android/api-level.h>
#endif
#if defined(__x86_64__) || defined(__i386__)
#include <xmmintrin.h>
#endif

namespace trackforge {
namespace {

constexpr float kPi = 3.14159265358979323846f;
// Render/convert chunk (frames); the callback renders in chunks of this size.
constexpr int kRenderChunk = 256;

int DeviceApiLevel() {
#if defined(__ANDROID__)
    return android_get_device_api_level();
#else
    return 34;
#endif
}

/**
 * Equal-power song crossfade of two front-end outputs at the output rate:
 * a = a·cos(t·π/2) + b·sin(t·π/2), t = (pos + i) / total.
 */
void MixEqualPower(float* a, const float* b, int frames, int channels, int64_t pos, int64_t total) {
    for (int i = 0; i < frames; ++i) {
        float t = 1.f;
        if (total > 0) {
            t = static_cast<float>(pos + i) / static_cast<float>(total);
            if (t < 0.f) t = 0.f;
            if (t > 1.f) t = 1.f;
        }
        const float gOut = std::cos(t * (kPi * 0.5f));
        const float gIn = std::sin(t * (kPi * 0.5f));
        float* fa = a + static_cast<size_t>(i) * static_cast<size_t>(channels);
        const float* fb = b + static_cast<size_t>(i) * static_cast<size_t>(channels);
        for (int c = 0; c < channels; ++c) fa[c] = fa[c] * gOut + fb[c] * gIn;
    }
}

/**
 * R8.3-06: flush denormals to zero on the audio thread (FPCR.FZ on AArch64,
 * FPSCR.FZ on ARMv7, FTZ|DAZ on x86), so a decaying reverb tail or filter state
 * never drops into slow subnormal arithmetic. Set on every callback (a few
 * cycles, no syscalls): a once-per-thread guard would need a thread_local, which
 * below API 29 is emulated TLS and allocates on first access in the callback.
 */
void EnableFlushToZero() {
#if defined(__aarch64__)
    uint64_t fpcr;
    asm volatile("mrs %0, fpcr" : "=r"(fpcr));
    fpcr |= (1ull << 24);
    asm volatile("msr fpcr, %0" : : "r"(fpcr));
#elif defined(__arm__) && defined(__ARM_FP)
    uint32_t fpscr;
    asm volatile("vmrs %0, fpscr" : "=r"(fpscr));
    fpscr |= (1u << 24);
    asm volatile("vmsr fpscr, %0" : : "r"(fpscr));
#elif defined(__x86_64__) || defined(__i386__)
    _mm_setcsr(_mm_getcsr() | 0x8040u);  // FTZ (bit 15) | DAZ (bit 6)
#endif
}

int IntegerBitsOf(oboe::AudioFormat format) {
    switch (format) {
        case oboe::AudioFormat::I16: return 16;
        case oboe::AudioFormat::I24: return 24;
        case oboe::AudioFormat::I32: return 32;
        default: return 0;
    }
}

}  // namespace

const char* EngineVersion() {
    return "0.10.0-m3-variant-swap";
}

// --- Engine::Impl -------------------------------------------------------------

class Engine::Impl : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
    friend class Engine;
    struct LoopCommand { bool on = false; int64_t start_ms = 0; int64_t end_ms = 0; };

public:
    Impl() { DspBus::Instance(); maintenance_ = std::thread([this] { Maintain(); }); }

    ~Impl() {
        maintenance_run_.store(false);
        maintenance_.join();
        CloseStream();
        if (primary_) primary_->Release();
        if (next_) next_->Release();
        ClearStemsUnlocked();
        ClearIncomingStemsUnlocked();
    }

    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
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

        DspBus::Instance().RequestDiscontinuity();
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
        DropPendingLoopUnlocked();
        NewItemUnlocked(clamped);
    }

    bool PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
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

        DspBus::Instance().RequestDiscontinuity();
        prepared_uri_ = uri ? uri : "";
        duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        transition_complete_.store(false, std::memory_order_release);

        primary_ = NewLaneUnlocked();
        const bool opened = primary_->Open(fd >= 0 ? ::dup(fd) : -1, prepared_uri_.c_str(), duration_ms, start_position_ms);
        has_primary_.store(opened, std::memory_order_release);
        failure_.store(opened ? 0 : 1, std::memory_order_release);
        if (duration_ms_.load(std::memory_order_relaxed) <= 0) {
            const int64_t from_file = primary_->DurationMs();
            if (from_file > 0) duration_ms_.store(from_file, std::memory_order_release);
        }


        // §8.6: a hard prepare is a discontinuity — adopt the policy rate for this source.
        desired_sample_rate_ = ChooseOutputRate(primary_->SourceSampleRate(), output_config_);
        if (StreamShapeStaleUnlocked()) {
            CloseStreamUnlocked();
        }

        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
        ClearLoopUnlocked();
        DropPendingLoopUnlocked();
        NewItemUnlocked(clamped);
        return opened;
    }

    bool PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        auto candidate = NewLaneUnlocked();
        if (!candidate->Open(fd >= 0 ? ::dup(fd) : -1, uri, duration_ms, start_position_ms)) return false;
        candidate->SetOutputRate(sample_rate_);
        candidate->Start();
        std::unique_ptr<DecodeLane> retired;
        std::unique_ptr<DecodeLane> retiredStems[kMaxStemLanes];
        {
            RealtimeGate::Write publication(gate_);
            if (xfade_active_.load() || variant_swap_active_.load()) return false;
            retired = std::move(next_);
            for (int i=0; i<kMaxStemLanes; ++i) retiredStems[i] = std::move(incoming_stem_lanes_[i]);
            incoming_stem_count_.store(0);
            next_duration_ms_ = candidate->DurationMs();
            next_uri_ = uri ? uri : "";
            next_ = std::move(candidate);
            has_next_.store(true, std::memory_order_release);
            gapless_armed_.store(false, std::memory_order_release);
            next_token_.store(token_counter_.fetch_add(1, std::memory_order_relaxed) + 1, std::memory_order_release);
        }
        return true;
    }

    void BeginTransition(int64_t crossfade_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
        if (!has_next_.load(std::memory_order_acquire) || !next_) return;

        if (crossfade_ms <= 0) {
            // The worker may have been stopped (stream rebuild); the join holds the
            // clock until this lane is ready (R8.3-05), so it must be decoding.
            next_->Start();
            gapless_armed_.store(true, std::memory_order_release);
            xfade_active_.store(false, std::memory_order_release);
            if (!has_primary_.load(std::memory_order_acquire) || !primary_ ||
                primary_->Drained() ||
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
        DspBus::Instance().PrepareNextFront();  // gate held: front B is clean before it sounds
        next_->Start();
        xfade_active_.store(true, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
    }

    /**
     * §9 manual skip with a 0 ms crossfade onto the prepared next track: promote it
     * now, whatever the primary position, as a hard skip (§8.10: DSP history is
     * cleared). Raises TransitionComplete. The outgoing lanes are released after the
     * gate is dropped so worker joins and FD closes never stall the callback.
     */
    bool PromoteNextNow() {
        std::lock_guard<std::mutex> lock(mutex_);
        std::unique_ptr<DecodeLane> retired;
        std::unique_ptr<DecodeLane> retiredStems[kMaxStemLanes];
        {
            RealtimeGate::Write publication(gate_);
            if (!has_next_.load(std::memory_order_acquire) || !next_) return false;
            if (next_->DecodeFailed()) {
                failure_.store(4, std::memory_order_release);
                AbortTransitionUnlocked();
                has_next_.store(false, std::memory_order_release);
                return false;
            }
            retired = std::move(primary_);
            for (int i = 0; i < kMaxStemLanes; ++i) retiredStems[i] = std::move(stem_lanes_[i]);
            stem_count_.store(0, std::memory_order_release);
            primary_ = std::move(next_);
            prepared_uri_ = next_uri_;
            next_uri_.clear();
            duration_ms_.store(next_duration_ms_, std::memory_order_release);
            next_duration_ms_ = 0;
            has_primary_.store(true, std::memory_order_release);
            has_next_.store(false, std::memory_order_release);
            if (sample_rate_ > 0) primary_->SetOutputRate(sample_rate_);
            if (playing_.load(std::memory_order_relaxed)) primary_->Start();
            position_ms_.store(primary_->PositionMs(), std::memory_order_release);
            ended_.store(false, std::memory_order_release);
            AbortTransitionUnlocked();
            ClearLoopUnlocked();
            DropPendingLoopUnlocked();
            DspBus::Instance().PromoteNext(/*crossfade=*/false, 0);  // gate held: callback idle
            DspBus::Instance().RequestDiscontinuity();
            transition_complete_.store(true, std::memory_order_release);
            AdvanceTokenAndPostBoundary(engine_frames_.load(std::memory_order_acquire), false);
        }
        return true;  // retired lanes are destroyed here, outside the gate
    }

    /**
     * §8.2 / §8.7 sample-accurate window end (≤0 clears). The lane applies its end
     * while decoding, and its worker starts at prepare, so by the time the host sets
     * the window it may already hold PCM past the end (a cue track would then
     * overlap the next one). A lane that has not sounded yet re-decodes from its
     * current frame under the new end; nothing is audible. "Sounded" is tracked by
     * the lane itself (first PCM pulled), not inferred from the transport: a lane
     * paused mid-song has sounded and is not re-decoded, and a lane whose Play()
     * came before its first buffer has not and is.
     */
    static void ApplyWindowEnd(DecodeLane* lane, int64_t end_ms) {
        if (!lane) return;
        lane->SetEndMs(end_ms);
        if (end_ms > 0 && !lane->HasSounded()) {
            lane->Redecode();
            windowRedecodes.fetch_add(1, std::memory_order_relaxed);
        }
    }

    void SetWindowEndMs(int64_t end_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        ApplyWindowEnd(primary_.get(), end_ms);
        for (int i = 0; i < kMaxStemLanes; ++i) ApplyWindowEnd(stem_lanes_[i].get(), end_ms);
    }

    /** Window end for the prepared next lane(s), so a gapless join lands on that sample. */
    void SetNextWindowEndMs(int64_t end_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        ApplyWindowEnd(next_.get(), end_ms);
        for (int i = 0; i < kMaxStemLanes; ++i) ApplyWindowEnd(incoming_stem_lanes_[i].get(), end_ms);
    }

    void StallNextLaneForTest(bool stalled) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (next_) next_->SetStalledForTest(stalled);
        for (int i = 0; i < kMaxStemLanes; ++i) {
            if (incoming_stem_lanes_[i]) incoming_stem_lanes_[i]->SetStalledForTest(stalled);
        }
    }

    void CancelNext() {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
        AbortTransitionUnlocked();
        DspBus::Instance().CancelNext();
        if (next_) {
            next_->Stop();
            next_->Release();
            next_.reset();
        }
        has_next_.store(false, std::memory_order_release);
        next_uri_.clear();
        next_duration_ms_ = 0;
        ClearIncomingStemsUnlocked();
        next_token_.store(0, std::memory_order_release);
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
        RealtimeGate::Write publication(gate_);
            if (!has_primary_.load() && StemCountUnlocked() == 0) { failure_.store(1); return; }
            // R8.6-06 / R8.6-02: a start from stopped/paused is a discontinuity, so a
            // pending rate (e.g. after a gapless rate mismatch) or auto perf-mode
            // change is adopted here, never while playback is continuous.
            if (!playing_.load(std::memory_order_acquire) && StreamNeedsReopenUnlocked()) {
                CloseStreamUnlocked();
                desired_sample_rate_ = ChooseOutputRate(CurrentSourceRateUnlocked(), output_config_);
            }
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
            if (!RequestStartLocked()) { failure_.store(3); playing_.store(false); }
        }
    }

    void Pause() {
        playing_.store(false, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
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
            if (stream_) stream_->requestPause();
        }
    }

    void Seek(int64_t position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
        {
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
        DspBus::Instance().RequestDiscontinuity();
        position_ms_.store(clamped, std::memory_order_release);
        next_token_.store(0, std::memory_order_release);
        // §8.3b events before the ended flag (see MarkEndedRealtime).
        PostEvent(TransportEventType::Discontinuity, engine_frames_.load(std::memory_order_acquire),
                  current_token_.load(std::memory_order_acquire), clamped, 1);
        const bool atEnd = duration > 0 && clamped >= duration;
        if (atEnd) {  // a seek to the end ends the item
            PostEvent(TransportEventType::EndOfStream, engine_frames_.load(std::memory_order_acquire),
                      current_token_.load(std::memory_order_acquire));
        }
        ended_.store(atEnd, std::memory_order_release);
        if (StemCountUnlocked() > 0) {
            SeekStemsUnlocked(clamped);
        } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
            primary_->Seek(clamped);
        }
    }

    void Release() {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
        playing_.store(false, std::memory_order_release);
        failure_.store(0, std::memory_order_release);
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
        DropPendingLoopUnlocked();
        DspBus::Instance().RequestStop();  // §8.10 Stop: stretch, limiter, reverb and EQ cleared
        current_token_.store(0, std::memory_order_release);
        next_token_.store(0, std::memory_order_release);
    }

    int64_t PositionMs() const { return position_ms_.load(std::memory_order_acquire); }

    int64_t DurationMs() const {
        return duration_ms_.load(std::memory_order_acquire);
    }

    bool IsPlaying() const { return playing_.load(std::memory_order_acquire); }
    int FailureCode() const { return failure_.load(std::memory_order_acquire); }
    bool IsBuffering() const { return buffering_.load(std::memory_order_acquire); }
    bool Ended() const { return ended_.load(std::memory_order_acquire); }
    // Lock-free: polled ~10 Hz by the host and must never take the realtime gate.
    std::string PreparedUri() const { return prepared_uri_.Read(); }
    bool HasNextPrepared() const { return has_next_.load(std::memory_order_acquire); }
    std::string NextUri() const { return has_next_.load(std::memory_order_acquire) ? next_uri_.Read() : std::string(); }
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
        // Delivered through a mailbox consumed at the next buffer start: loop edits
        // never take the realtime gate, so they cannot make the callback skip.
        loop_mailbox_.Publish(LoopCommand{true, start_ms < 0 ? 0 : start_ms, end_ms});
    }

    void ClearLoop() {
        loop_mailbox_.Publish(LoopCommand{false, 0, 0});
    }

    /** Callback (buffer start): adopt the latest loop edit. */
    void ApplyLoopCommandRealtime(const LoopCommand& cmd) {
        if (!cmd.on) {
            ClearLoopUnlocked();
            return;
        }
        loop_start_ms_.store(cmd.start_ms, std::memory_order_release);
        loop_end_ms_.store(cmd.end_ms, std::memory_order_release);
        wrap_captured_frames_.store(0, std::memory_order_release);
        loop_on_.store(true, std::memory_order_release);
    }

    /** Control thread under the gate: forget loop edits queued for the old track. */
    void DropPendingLoopUnlocked() {
        LoopCommand stale;
        loop_mailbox_.Consume(stale);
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
        DspBus::Instance().RequestDiscontinuity();
        position_ms_.store(seek_ms, std::memory_order_release);
        const int64_t wraps = loop_wrap_count_.fetch_add(1, std::memory_order_acq_rel) + 1;
        PostEvent(TransportEventType::LoopWrap, ChunkFrame(static_cast<int>(wrap_at)),
                  current_token_.load(std::memory_order_relaxed), wraps);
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
        RealtimeGate::Write publication(gate_);
        return EnsureStreamLocked();
    }

    void CloseStream() {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
        CloseStreamUnlocked();
    }

    void RebuildStream(int sample_rate_override_hz, bool resume_playing, int64_t resume_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RebuildStreamLocked(sample_rate_override_hz, resume_playing, resume_position_ms);
    }

    /** mutex_ held. Close/reopen the stream (§8.6.1 rate reopen), keep lanes, re-seek. */
    void RebuildStreamLocked(int sample_rate_override_hz, bool resume_playing, int64_t resume_position_ms) {
        RealtimeGate::Write publication(gate_);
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

        {
            OutputConfig policy = output_config_;
            if (sample_rate_override_hz > 0) policy.forcedRateHz = sample_rate_override_hz;
            desired_sample_rate_ = ChooseOutputRate(CurrentSourceRateUnlocked(), policy);
        }
        // §8.6.1 / §8.10 rate reopen: stretch flushed, limiter drained, reverb cleared.
        DspBus::Instance().RequestDiscontinuity();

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
                if (!RequestStartLocked()) { failure_.store(3); playing_.store(false); }
            } else if (has_primary_.load(std::memory_order_acquire) && primary_) {
                primary_->Start();
                playing_.store(true, std::memory_order_release);
                if (!RequestStartLocked()) { failure_.store(3); playing_.store(false); }
            }
        }
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* /*stream*/,
        void* audioData,
        int32_t numFrames) override {
        RealtimeScope realtime;
        EnableFlushToZero();
        RealtimeGate::Read read(gate_);
        if (!read) {
            std::memset(audioData, 0, static_cast<size_t>(numFrames) * kChannelCount * stream_bytes_per_sample_);
            buffering_.store(true, std::memory_order_release);
            callbackUnderruns.fetch_add(1, std::memory_order_relaxed);
            callbackGateSkips.fetch_add(1, std::memory_order_relaxed);
            AdvanceEngineFrames(numFrames);  // the stream consumed these frames (§8.3a frame domain)
            return oboe::DataCallbackResult::Continue;
        }
        LoopCommand loop;
        if (loop_mailbox_.Consume(loop)) ApplyLoopCommandRealtime(loop);
        if (const int command = promotion_.load(std::memory_order_acquire)) PromoteRealtime(command);
        if (stream_bits_ == 0) {
            auto* out = static_cast<float*>(audioData);
            for (int offset = 0; offset < numFrames; offset += kRenderChunk) {
                Render(out + offset * kChannelCount, std::min(kRenderChunk, numFrames - offset));
            }
            return oboe::DataCallbackResult::Continue;
        }
        // Integer delivery (R8.6-07): render float (dithered by the bus), then convert.
        auto* bytes = static_cast<uint8_t*>(audioData);
        for (int offset = 0; offset < numFrames; offset += kRenderChunk) {
            const int n = std::min(kRenderChunk, numFrames - offset);
            Render(convert_scratch_.data(), n);
            const size_t samples = static_cast<size_t>(n) * kChannelCount;
            uint8_t* dst = bytes + static_cast<size_t>(offset) * kChannelCount * stream_bytes_per_sample_;
            if (stream_bits_ == 16) ConvertFloatToI16(convert_scratch_.data(), reinterpret_cast<int16_t*>(dst), samples);
            else if (stream_bits_ == 24) ConvertFloatToI24Packed(convert_scratch_.data(), dst, samples);
            else ConvertFloatToI32(convert_scratch_.data(), reinterpret_cast<int32_t*>(dst), samples);
        }
        return oboe::DataCallbackResult::Continue;
    }

    /**
     * §21.3 offline render harness (R21.3-01): the callback path (gate, loop
     * mailbox, pending promotion, chunked Render) with float output, driven by the
     * caller instead of Oboe. Same samples the IAudioSink input would carry.
     */
    int RenderOffline(float* out, int32_t numFrames) {
        if (out == nullptr || numFrames <= 0) return 0;
        RealtimeScope realtime;
        EnableFlushToZero();
        RealtimeGate::Read read(gate_);
        if (!read) {
            std::memset(out, 0, static_cast<size_t>(numFrames) * kChannelCount * sizeof(float));
            return 0;
        }
        LoopCommand loop;
        if (loop_mailbox_.Consume(loop)) ApplyLoopCommandRealtime(loop);
        if (const int command = promotion_.load(std::memory_order_acquire)) PromoteRealtime(command);
        for (int offset = 0; offset < numFrames; offset += kRenderChunk) {
            Render(out + static_cast<size_t>(offset) * kChannelCount, std::min(kRenderChunk, numFrames - offset));
        }
        return numFrames;
    }

    /**
     * One render chunk. Wraps the transport render with the §8.3b event bookkeeping: the
     * engine output-frame counter (the stream's frame domain, so the drainer can map an
     * event frame to its presentation time) and the end of an underrun episode.
     */
    oboe::DataCallbackResult Render(float* out, int32_t numFrames) {
        chunk_underran_ = false;
        chunk_out_frames_ = numFrames;
        chunk_src_frames_ = numFrames;
        RenderTransport(out, numFrames);
        if (!chunk_underran_) EndUnderrun();
        AdvanceEngineFrames(numFrames);
        return oboe::DataCallbackResult::Continue;
    }

    oboe::DataCallbackResult RenderTransport(float* out, int32_t numFrames) {
        const int channels = channel_count_;
        const size_t samples = static_cast<size_t>(numFrames) * static_cast<size_t>(channels);

        // Source frames may exceed out frames when tempo > 1× (§8.5).
        const int srcFrames = DspSourceFramesFor(numFrames);
        const size_t srcSamples =
            static_cast<size_t>(std::max(srcFrames, numFrames)) * static_cast<size_t>(channels);
        chunk_src_frames_ = srcFrames > 0 ? srcFrames : numFrames;


        const bool playing = playing_.load(std::memory_order_acquire);
        const bool xfade = xfade_active_.load(std::memory_order_acquire);
        const bool vswap = variant_swap_active_.load(std::memory_order_acquire);
        const bool has_p = has_primary_.load(std::memory_order_acquire);
        const bool has_n = has_next_.load(std::memory_order_acquire);
        const int stems = stem_count_.load(std::memory_order_acquire);
        const int incoming = incoming_stem_count_.load(std::memory_order_acquire);
        // A queue transition into incoming stems crossfades through front B (§8.1).
        const bool stemXfade = vswap && stem_transition_.load(std::memory_order_acquire);

        if (!playing) {
            std::memset(out, 0, samples * sizeof(float));
            return oboe::DataCallbackResult::Continue;
        }

        if (DspCountInActive()) {
            count_in_running_ = true;
            std::memset(scratch_a_.data(), 0, samples * sizeof(float));
            DspProcessBus(scratch_a_.data(), numFrames, out, numFrames, channels);
            return oboe::DataCallbackResult::Continue;
        }
        if (count_in_running_) {
            count_in_running_ = false;
            PostEvent(TransportEventType::CountInDone, ChunkFrame(0), current_token_.load(std::memory_order_relaxed));
        }

        // §8.3b R8.3b-05 (BN-231): a stem lane's decode error stops the graph and reports it;
        // the host cuts to the next item. A single primary lane's error is handled where the
        // lane drains (below): what it decoded still plays, then the engine cuts to a healthy
        // pre-opened next lane itself, or stops and reports when there is none.
        if (LanesFailed(stem_lanes_, stems)) {
            failure_.store(2, std::memory_order_release); playing_.store(false, std::memory_order_release);
            PostDecodeError(current_token_.load(std::memory_order_relaxed), false);
            std::memset(out, 0, samples * sizeof(float)); return oboe::DataCallbackResult::Continue;
        }
        if (has_n && ((next_ && next_->DecodeFailed()) || LanesFailed(incoming_stem_lanes_, incoming))) {
            failure_.store(4, std::memory_order_release);
            AbortTransitionUnlocked();
            has_next_.store(false, std::memory_order_release);
            // Keep healthy current audio; failed incoming ownership is reclaimed on
            // the next control cancellation/preparation, never on this callback.
            std::memset(out, 0, samples * sizeof(float)); return oboe::DataCallbackResult::Continue;
        }
        // Song crossfades pull the incoming song at its own tempo (front B, R8.1-01).
        const int srcNext = (xfade || stemXfade) ? DspBus::Instance().SourceFramesForNext(numFrames) : srcFrames;
        bool ready = stems > 0 ? LanesReady(stem_lanes_, stems, srcFrames) : (!primary_ || primary_->Ready(srcFrames));
        if (vswap || xfade) ready = ready && (incoming > 0 ? LanesReady(incoming_stem_lanes_, incoming, srcNext) : (next_ && next_->Ready(srcNext)));
        buffering_.store(!ready, std::memory_order_release);
        if (!ready) callbackUnderruns.fetch_add(1, std::memory_order_relaxed);
        if (!ready) {
            NoteUnderrun(0, numFrames);  // R8.3-05 lane starvation: the clock holds
            std::memset(out, 0, samples * sizeof(float));
            return oboe::DataCallbackResult::Continue;
        }
        const int64_t buf_start_ms = position_ms_.load(std::memory_order_relaxed);
        DspSetSourceTimeMs(buf_start_ms);

        if (vswap) {
            const size_t mixSamples = static_cast<size_t>(srcFrames) * static_cast<size_t>(channels);

            if (stems > 0) {
                MixLaneArray(stem_lanes_, stem_gains_, stem_ramps_, stem_gain_snap_, stems, scratch_a_.data(), srcFrames, channels);
            } else if (has_p && primary_) {
                primary_->PullInterleaved(scratch_a_.data(), srcFrames, channels);
            } else {
                std::memset(scratch_a_.data(), 0, mixSamples * sizeof(float));
            }
            if (incoming > 0) {
                MixLaneArray(incoming_stem_lanes_, incoming_stem_gains_, incoming_ramps_, incoming_gain_snap_, incoming,
                             scratch_c_.data(), srcNext, channels);
            } else if (has_n && next_) {
                next_->PullInterleaved(scratch_c_.data(), srcNext, channels);
            } else {
                // Front B may read srcNext (> srcFrames when B is faster) frames of it.
                std::memset(scratch_c_.data(), 0,
                            static_cast<size_t>(std::max(srcFrames, srcNext)) * static_cast<size_t>(channels) * sizeof(float));
            }

            int64_t pos = xfade_pos_frames_.load(std::memory_order_relaxed);
            const int64_t total = xfade_total_frames_.load(std::memory_order_relaxed);
            if (stemXfade) {
                auto& bus = DspBus::Instance();
                bus.ProcessFront(0, scratch_a_.data(), srcFrames, out, numFrames, channels);
                bus.ProcessFront(1, scratch_c_.data(), srcNext, scratch_b_.data(), numFrames, channels);
                MixEqualPower(out, scratch_b_.data(), numFrames, channels, pos, total);
                bus.ProcessShared(out, numFrames, channels);
            } else for (int i = 0; i < srcFrames; ++i) {
                float t = 1.f;
                if (total > 0) {
                    t = (static_cast<float>(pos) + static_cast<float>(i) * numFrames / srcFrames) / static_cast<float>(total);
                    if (t < 0.f) t = 0.f;
                    if (t > 1.f) t = 1.f;
                }
                const float g_out = std::cos(t * (kPi * 0.5f));
                const float g_in = std::sin(t * (kPi * 0.5f));
                for (int c = 0; c < channels; ++c) {
                    const size_t idx = static_cast<size_t>(i) * channels + static_cast<size_t>(c);
                    scratch_a_[idx] = scratch_a_[idx] * g_out + scratch_c_[idx] * g_in;
                }

            }
            pos += numFrames;
            xfade_pos_frames_.store(pos, std::memory_order_relaxed);
            if (!stemXfade) DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
            if (stems > 0) {
                position_ms_.store(StemPositionMsUnlocked(), std::memory_order_release);
            } else if (has_p && primary_) {
                position_ms_.store(primary_->PositionMs(), std::memory_order_release);
            }
            if (pos >= total) {
                PromoteRealtime(stemXfade ? 3 : 2);
            }
        } else if (stems > 0) {
            const bool gaplessStems = stem_gapless_armed_.load(std::memory_order_acquire) && incoming > 0;
            int tail = 0;
            if (gaplessStems && StemJoinInBuffer(stems, srcFrames, &tail)) {
                // BN-082 / R8.3-02: the join is frame-based. Every current stem lane
                // has reached EOS and the longest holds [tail] frames; the incoming
                // set starts on the next sample, inside this buffer.
                if (!LanesReady(incoming_stem_lanes_, incoming, srcFrames - tail) ||
                    retirement_pending_.load(std::memory_order_acquire)) {
                    HoldAtJoin(out, samples);
                    return oboe::DataCallbackResult::Continue;
                }
                if (tail > 0) MixStemLanes(scratch_a_.data(), tail, channels);
                PromoteRealtime(3, tail);
                if (tail < srcFrames) {
                    MixStemLanes(scratch_a_.data() + static_cast<size_t>(tail) * static_cast<size_t>(channels),
                                 srcFrames - tail, channels);
                }
                position_ms_.store(StemPositionMsUnlocked(), std::memory_order_release);
                DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
                return oboe::DataCallbackResult::Continue;
            }
            MixStemLanes(scratch_a_.data(), srcFrames, channels);
            const bool wrapped = ApplyLoopWrap(scratch_a_.data(), srcFrames, channels, buf_start_ms);
            DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
            if (!wrapped) {
                const int64_t pos = StemPositionMsUnlocked();
                position_ms_.store(pos, std::memory_order_release);
                const int64_t duration = duration_ms_.load(std::memory_order_acquire);
                if (duration > 0 && pos >= duration) {
                    if (gaplessStems) {
                        // Armed: the join waits for the last decoded sample of every
                        // stem lane (the ms duration truncates), handled above.
                        if (StemLanesDrained(stems)) PromoteRealtime(3);
                    } else {
                        position_ms_.store(duration, std::memory_order_release);
                        playing_.store(false, std::memory_order_release);
                        MarkEndedRealtime();
                    }
                }
            }
        } else if (xfade && has_p && has_n && primary_ && next_) {
            // Each song runs through its own front end at its own tempo (R8.1-01);
            // the outputs are summed equal-power into the one shared chain.
            auto& bus = DspBus::Instance();
            primary_->PullInterleaved(scratch_a_.data(), srcFrames, channels);
            next_->PullInterleaved(scratch_b_.data(), srcNext, channels);
            bus.ProcessFront(0, scratch_a_.data(), srcFrames, out, numFrames, channels);
            bus.ProcessFront(1, scratch_b_.data(), srcNext, scratch_c_.data(), numFrames, channels);
            int64_t pos = xfade_pos_frames_.load(std::memory_order_relaxed);
            const int64_t total = xfade_total_frames_.load(std::memory_order_relaxed);
            MixEqualPower(out, scratch_c_.data(), numFrames, channels, pos, total);
            pos += numFrames;
            xfade_pos_frames_.store(pos, std::memory_order_relaxed);
            bus.ProcessShared(out, numFrames, channels);
            position_ms_.store(primary_->PositionMs(), std::memory_order_release);

            if (pos >= total) {
                PromoteRealtime(1);
            }
        } else if (has_p && primary_) {
            const bool gaplessStemsArmed = stem_gapless_armed_.load(std::memory_order_acquire) && incoming > 0;
            // BN-231: a primary that failed to decode joins a healthy pre-opened next item at
            // its last decoded sample, armed or not (R8.3b-05 hard cut, frame-exact).
            const bool failedCut = primary_->DecodeFailed() && has_n && next_ && !next_->DecodeFailed() && incoming == 0;
            const bool gaplessNextArmed = (gapless_armed_.load(std::memory_order_acquire) || failedCut) && has_n && next_;
            int tail = 0;
            if ((gaplessStemsArmed || gaplessNextArmed) && LaneJoinInBuffer(primary_.get(), srcFrames, &tail)) {
                // R8.3-02: the primary reached EOS with [tail] frames left, so the
                // join falls inside this buffer. R8.3-05: when the incoming lane(s)
                // cannot supply the rest yet, nothing is pulled and the clock holds.
                const int rest = srcFrames - tail;
                const bool incomingReady = gaplessStemsArmed ? LanesReady(incoming_stem_lanes_, incoming, rest)
                                                             : next_->Ready(rest);
                if (!incomingReady || retirement_pending_.load(std::memory_order_acquire)) {
                    HoldAtJoin(out, samples);
                    return oboe::DataCallbackResult::Continue;
                }
                if (tail > 0) primary_->PullInterleaved(scratch_a_.data(), tail, channels);
                PromoteRealtime(gaplessStemsArmed ? 3 : 1, tail);
                float* restOut = scratch_a_.data() + static_cast<size_t>(tail) * static_cast<size_t>(channels);
                if (rest > 0) {
                    if (gaplessStemsArmed) MixStemLanes(restOut, rest, channels);
                    else if (primary_) primary_->PullInterleaved(restOut, rest, channels);
                }
                if (gaplessStemsArmed) position_ms_.store(StemPositionMsUnlocked(), std::memory_order_release);
                else if (primary_) position_ms_.store(primary_->PositionMs(), std::memory_order_release);
                DspProcessBus(scratch_a_.data(), srcFrames, out, numFrames, channels);
                return oboe::DataCallbackResult::Continue;
            }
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
            const bool drained = primary_->Drained();

            if (drained && primary_->DecodeFailed() && incoming == 0) {
                // §8.3b R8.3b-05 (BN-231): mid-track decode error. Everything decoded before
                // the error has played; hard-cut to a healthy pre-opened next item at this
                // sample (PromoteRealtime reports the error and the boundary), else stop and
                // report so the host cuts to the next item itself.
                if (has_next_.load(std::memory_order_acquire) && next_ && !next_->DecodeFailed()) {
                    PromoteRealtime(1);
                } else {
                    failure_.store(2, std::memory_order_release);
                    playing_.store(false, std::memory_order_release);
                    PostDecodeError(current_token_.load(std::memory_order_relaxed), false);
                }
            } else if (past_end || drained) {
                const bool gaplessNext = gapless_armed_.load(std::memory_order_acquire) &&
                                         has_next_.load(std::memory_order_acquire);
                const bool gaplessStems = stem_gapless_armed_.load(std::memory_order_acquire) && incoming > 0;
                if ((gaplessNext || gaplessStems) && !drained) {
                    // The ms duration truncates (and tag durations can be short): a
                    // gapless join waits for the lane's last decoded sample, never
                    // cutting the tail (§8.2 R8.2-02, ≤1 sample).
                } else if (gaplessStems) {
                    PromoteRealtime(3);
                } else if (gaplessNext) {
                    PromoteRealtime(1);
                } else {
                    if (duration > 0) position_ms_.store(duration, std::memory_order_release);
                    playing_.store(false, std::memory_order_release);
                    MarkEndedRealtime();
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
                MarkEndedRealtime();
            }
        }

        return oboe::DataCallbackResult::Continue;
    }

    int StemCount() const { return StemCountUnlocked(); }
    int IncomingStemCount() const { return IncomingStemCountUnlocked(); }

    int64_t CurrentItemToken() const { return current_token_.load(std::memory_order_acquire); }
    int64_t NextItemToken() const { return next_token_.load(std::memory_order_acquire); }
    uint64_t DroppedEvents() { return rt_events_.Dropped() + ctl_events_.Dropped(); }

    /**
     * §8.3b R8.3b-01/03 consumer (one non-realtime transport thread; serialized here). Pops
     * events from the callback's SPSC ring and the control queue in sequence order, never
     * merging or coalescing, and stamps each with its presentation time: the stream's latest
     * `getTimestamp(CLOCK_MONOTONIC)` (sampled here, off the callback, §8.3a R8.3a-01) maps the
     * event's engine frame; without one, the R8.3a-06 buffer-size fallback is used.
     */
    int DrainEvents(TransportEvent* out, int max) {
        std::lock_guard<std::mutex> drain(drain_mutex_);
        bool haveTs = false;
        int64_t tsFrame = 0, tsNs = 0;
        int rate = 0;
        int64_t buffered = 0;
        const int64_t base = stream_frame_base_.load(std::memory_order_acquire);
        {
            // try_lock: a long prepare must not stall the transport thread; it then uses the fallback.
            std::unique_lock<std::mutex> lock(mutex_, std::try_to_lock);
            rate = info_rate_.load(std::memory_order_acquire);
            buffered = info_buffer_.load(std::memory_order_acquire);
            if (lock.owns_lock() && stream_) {
                auto ts = stream_->getTimestamp(CLOCK_MONOTONIC);
                if (ts.error() == oboe::Result::OK) {
                    haveTs = true;
                    tsFrame = ts.value().position;
                    tsNs = ts.value().timestamp;
                }
            }
        }
        if (rate <= 0) rate = 48000;  // no stream opened yet (info_rate_ is the published rate)
        const int64_t now = std::chrono::duration_cast<std::chrono::nanoseconds>(
                                std::chrono::steady_clock::now().time_since_epoch()).count();
        const int64_t written = engine_frames_.load(std::memory_order_acquire);
        int n = 0;
        while (n < max) {
            TransportEvent a, b;
            const bool haveA = rt_events_.Peek(&a);
            const bool haveB = ctl_events_.Peek(&b);
            if (!haveA && !haveB) break;
            TransportEvent e;
            if (haveA && (!haveB || a.seq < b.seq)) rt_events_.Pop(&e);
            else ctl_events_.Pop(&e);
            e.presentationNs = PresentationNs(e.frame, rate, haveTs, base, tsFrame, tsNs, written, buffered, now);
            out[n++] = e;
        }
        return n;
    }

private:
    // --- §8.3b transport events (producers) -------------------------------------
    /** Realtime-safe on the callback (SPSC push, no lock/alloc); control threads use the queue. */
    void PostEvent(TransportEventType type, int64_t frame, int64_t token, int64_t a0 = 0, int64_t a1 = 0,
                   int64_t a2 = 0) {
        TransportEvent e;
        e.seq = event_seq_.fetch_add(1, std::memory_order_relaxed) + 1;
        e.type = static_cast<int32_t>(type);
        e.frame = frame;
        e.token = token;
        e.arg0 = a0;
        e.arg1 = a1;
        e.arg2 = a2;
        if (realtimeThread) rt_events_.Push(e);
        else ctl_events_.Push(e);
    }
    /** Callback only: engine output frame of source frame [srcOffset] of the current chunk. */
    int64_t ChunkFrame(int srcOffset) const {
        int64_t out = srcOffset < 0 ? 0 : srcOffset;
        if (chunk_src_frames_ > 0 && chunk_src_frames_ != chunk_out_frames_) {
            out = out * chunk_out_frames_ / chunk_src_frames_;
        }
        if (out > chunk_out_frames_) out = chunk_out_frames_;
        return render_frame_ + out;
    }
    void AdvanceEngineFrames(int frames) {
        render_frame_ += frames;
        engine_frames_.store(render_frame_, std::memory_order_release);
    }
    /** The event is published before the flag, so a drainer that has seen the flag finds it. */
    void MarkEndedRealtime() {
        PostEvent(TransportEventType::EndOfStream, ChunkFrame(chunk_src_frames_),
                  current_token_.load(std::memory_order_relaxed));
        ended_.store(true, std::memory_order_release);
    }
    void PostDecodeError(int64_t token, bool advanced) {
        const int64_t frame = realtimeThread ? ChunkFrame(0) : engine_frames_.load(std::memory_order_acquire);
        PostEvent(TransportEventType::DecodeError, frame, token, /*code=*/2,
                  position_ms_.load(std::memory_order_relaxed), advanced ? 1 : 0);
    }
    /** Callback: a silent chunk of an underrun or join hold; the episode starts with an event. */
    void NoteUnderrun(int lane, int frames) {
        chunk_underran_ = true;
        if (!in_underrun_) {
            in_underrun_ = true;
            underrun_lane_ = lane;
            underrun_frames_ = 0;
            PostEvent(TransportEventType::Underrun, ChunkFrame(0), current_token_.load(std::memory_order_relaxed), lane, 0);
        }
        underrun_frames_ += frames;
    }
    /** Callback: the episode ended (audio resumed, or the transport stopped); reports its length. */
    void EndUnderrun() {
        if (!in_underrun_) return;
        in_underrun_ = false;
        PostEvent(TransportEventType::Underrun, ChunkFrame(0), current_token_.load(std::memory_order_relaxed),
                  underrun_lane_, underrun_frames_);
    }
    /** A queue transition was promoted: the pre-opened item becomes current (R8.3b-02 TrackBoundary). */
    void AdvanceTokenAndPostBoundary(int64_t frame, bool /*realtime*/) {
        const int64_t incoming = next_token_.exchange(0, std::memory_order_acq_rel);
        current_token_.store(incoming, std::memory_order_release);
        PostEvent(TransportEventType::TrackBoundary, frame, incoming);
    }
    /** mutex_ held: a hard prepare starts a new item (token) at [startMs]. */
    void NewItemUnlocked(int64_t startMs) {
        const int64_t token = token_counter_.fetch_add(1, std::memory_order_relaxed) + 1;
        current_token_.store(token, std::memory_order_release);
        next_token_.store(0, std::memory_order_release);
        PostEvent(TransportEventType::Discontinuity, engine_frames_.load(std::memory_order_acquire), token, startMs, 0);
    }

    /**
     * R8.3-05 at a gapless join: the incoming lane(s) cannot cover the rest of this
     * buffer. Output silence without pulling any lane or advancing the transport
     * clock, so the outgoing tail and the incoming head stay sample-continuous once
     * the rings refill (the silence is inserted, never substituted for audio).
     */
    void HoldAtJoin(float* out, size_t samples) {
        buffering_.store(true, std::memory_order_release);
        callbackUnderruns.fetch_add(1, std::memory_order_relaxed);
        callbackJoinUnderruns.fetch_add(1, std::memory_order_relaxed);
        NoteUnderrun(-1, chunk_out_frames_);
        std::memset(out, 0, samples * sizeof(float));
    }
    /**
     * True when [lane] has decoded its last sample (EOS, no seek pending) and at
     * most [frames] remain buffered: its end falls inside a buffer of [frames].
     * EOS is stored after the final ring push, so the buffered count is final.
     */
    static bool LaneJoinInBuffer(const DecodeLane* lane, int frames, int* tail) {
        if (!lane || !lane->Eos() || lane->SeekPending()) return false;
        const size_t buffered = lane->BufferedFrames();
        if (buffered > static_cast<size_t>(frames)) return false;
        *tail = static_cast<int>(buffered);
        return true;
    }
    /** Same for a stem graph: every lane at EOS; [tail] is the longest remainder. */
    bool StemJoinInBuffer(int count, int frames, int* tail) const {
        int longest = 0;
        bool any = false;
        for (int i = 0; i < count; ++i) {
            if (!stem_lanes_[i]) continue;
            int t = 0;
            if (!LaneJoinInBuffer(stem_lanes_[i].get(), frames, &t)) return false;
            longest = std::max(longest, t);
            any = true;
        }
        if (!any) return false;
        *tail = longest;
        return true;
    }
    bool StemLanesDrained(int count) const {
        for (int i = 0; i < count; ++i) if (stem_lanes_[i] && !stem_lanes_[i]->Drained()) return false;
        return true;
    }
    static bool LanesReady(std::unique_ptr<DecodeLane>* lanes, int count, int frames) {
        for (int i = 0; i < count; ++i) if (lanes[i] && !lanes[i]->Ready(frames)) return false;
        return true;
    }
    static bool LanesFailed(std::unique_ptr<DecodeLane>* lanes, int count) {
        for (int i = 0; i < count; ++i) if (lanes[i] && lanes[i]->DecodeFailed()) return true;
        return false;
    }
    /**
     * Commands: 1 next song (gapless or crossfade), 2 variant/stem swap (same song,
     * queue stays put), 3 queue transition into an incoming stem set (raises
     * transition_complete). [split_frame] is the source frame of this buffer where
     * a gapless boundary falls (R8.3-02).
     */
    void PromoteRealtime(int command, int split_frame = 0) {
        if (retirement_pending_.load(std::memory_order_acquire)) {
            promotion_.store(command, std::memory_order_release);
            return; // one retirement slot; retry next buffer, never discard transport
        }
        if ((next_ && next_->DecodeFailed()) || LanesFailed(incoming_stem_lanes_, IncomingStemCountUnlocked())) {
            failure_.store(4, std::memory_order_release); AbortTransitionUnlocked(); has_next_.store(false, std::memory_order_release); return;
        }
        const bool incomingStems = (command == 2 || command == 3) && IncomingStemCountUnlocked() > 0;
        if (command == 3 && !incomingStems) return;
        if (!incomingStems && !next_) return;
        // §8.3b: a queue transition out of a lane that failed to decode reports the error
        // first (the engine cut to the next item itself), then the boundary.
        const bool outgoingFailed = command != 2 && ((primary_ && primary_->DecodeFailed()) ||
                                                     LanesFailed(stem_lanes_, StemCountUnlocked()));
        if (outgoingFailed) PostDecodeError(current_token_.load(std::memory_order_relaxed), true);
        if (command != 2) {
            // §8.1 dual front end: a crossfade hands over to front B; a gapless join
            // steps the current front to the next song's trim/RG at the boundary.
            const bool crossfaded = xfade_active_.load(std::memory_order_acquire) ||
                                    (command == 3 && variant_swap_active_.load(std::memory_order_acquire));
            DspBus::Instance().PromoteNext(crossfaded, split_frame);
        }
        retired_primary_ = std::move(primary_);
        for (int i=0; i<kMaxStemLanes; ++i) retired_stems_[i] = std::move(stem_lanes_[i]);
        stem_count_.store(0, std::memory_order_release);
        if (incomingStems) {
            const int count = IncomingStemCountUnlocked();
            for (int i=0; i<count; ++i) {
                stem_lanes_[i] = std::move(incoming_stem_lanes_[i]);
                stem_gains_[i].store(incoming_stem_gains_[i].load(std::memory_order_relaxed));
                stem_ramps_[i] = incoming_ramps_[i];  // the fader position carries over
            }
            stem_count_.store(count, std::memory_order_release);
            incoming_stem_count_.store(0, std::memory_order_release);
            prepared_uri_.swap(incoming_logical_uri_);
            duration_ms_.store(incoming_duration_ms_, std::memory_order_release);
            position_ms_.store(StemPositionMsUnlocked(), std::memory_order_release);
            has_primary_.store(false, std::memory_order_release);
        } else {
            primary_ = std::move(next_);
            prepared_uri_.swap(next_uri_);
            duration_ms_.store(next_duration_ms_, std::memory_order_release);
            position_ms_.store(primary_->PositionMs(), std::memory_order_release);
            has_primary_.store(true, std::memory_order_release);
        }
        has_next_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        AbortTransitionUnlocked();
        if (command == 1 || command == 3) {
            transition_complete_.store(true, std::memory_order_release);
            // R8.3b-02/03 TrackBoundary at the incoming item's first sample in this buffer.
            AdvanceTokenAndPostBoundary(realtimeThread ? ChunkFrame(split_frame) : engine_frames_.load(std::memory_order_acquire),
                                        realtimeThread);
        } else {
            next_token_.store(0, std::memory_order_release);  // variant swap: same queue item
        }
        retirement_pending_.store(true, std::memory_order_release);
    }

    void Maintain() {
        while (maintenance_run_.load(std::memory_order_acquire)) {
            if (rebuild_requested_.exchange(false, std::memory_order_acq_rel)) {
                std::lock_guard<std::mutex> lock(mutex_);
                // Only rebuild the stream that actually failed: a prepare/rebuild may
                // already have replaced it, and reopening that fresh stream would glitch.
                oboe::AudioStream* failed = failed_stream_.exchange(nullptr, std::memory_order_acq_rel);
                if (stream_ && (failed == nullptr || failed == stream_.get())) {
                    RebuildStreamLocked(0, false, position_ms_.load(std::memory_order_acquire));
                }
            }
            // R8.1-01: clear front ends the callback released at a crossfade
            // promotion or cancel. Under mutex_ (serialized with SetSampleRate and
            // PrepareNextFront), never under the gate: the callback keeps running.
            if (DspBus::Instance().HasDirtyFront()) {
                std::lock_guard<std::mutex> lock(mutex_);
                DspBus::Instance().ServiceSpareFronts();
            }
            if (retirement_pending_.load(std::memory_order_acquire)) {
                // BN-180: the retirement slot is a single-slot SPSC handoff, so it
                // never takes the realtime gate. The promoter (callback, or a control
                // thread holding the gate) fills retired_* only while the flag is
                // clear and then raises it (release); this thread empties the slot
                // only while the flag is raised and then clears it (release).
                // Taking the gate here made a callback that arrived ~1 ms after every
                // gapless promotion output a silent buffer: a dropout right after the
                // join (R8.3-05), seen as gapless_join failures on Linux CI.
                std::unique_ptr<DecodeLane> retired;
                std::unique_ptr<DecodeLane> retiredStems[kMaxStemLanes];
                {
                    std::lock_guard<std::mutex> lock(mutex_);
                    retired = std::move(retired_primary_);
                    for (int i=0; i<kMaxStemLanes; ++i) retiredStems[i] = std::move(retired_stems_[i]);
                    retirement_pending_.store(false, std::memory_order_release);
                }
                // Destruction, decoder joins and FD close occur after the handoff.
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }

    static int64_t ClampMs(int64_t ms, int64_t duration) {
        if (ms < 0) return 0;
        if (duration > 0 && ms > duration) return duration;
        return ms;
    }

    void AbortTransitionUnlocked() {
        promotion_.store(0, std::memory_order_release);
        xfade_active_.store(false, std::memory_order_release);
        variant_swap_active_.store(false, std::memory_order_release);
        gapless_armed_.store(false, std::memory_order_release);
        stem_transition_.store(false, std::memory_order_release);
        stem_gapless_armed_.store(false, std::memory_order_release);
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
            stem_ramps_[i].Snap(1.f);
        }
        stem_gain_snap_.store(true, std::memory_order_release);
    }

    void MixStemLanes(float* mix, int frames, int channels) {
        MixLaneArray(stem_lanes_, stem_gains_, stem_ramps_, stem_gain_snap_, StemCountUnlocked(), mix, frames, channels);
    }

    /**
     * Σ lanes with per-lane gain (§8.1 lane gain → Σ). Fader/mute/solo targets are
     * atomics written by the host; the callback ramps each lane to its target over
     * 20 ms (§8.3) so a mute or fader move never clicks. Muted lanes keep pulling
     * so they stay sample-aligned (R8.1-03).
     */
    void MixLaneArray(
        std::unique_ptr<DecodeLane>* lanes,
        std::atomic<float>* gains,
        LinearRamp* ramps,
        std::atomic<bool>& snap,
        int count,
        float* mix,
        int frames,
        int channels) {
        const size_t samples = static_cast<size_t>(std::max(frames, 0)) *
                               static_cast<size_t>(std::max(channels, 0));
        if (samples == 0) return;
        std::memset(mix, 0, samples * sizeof(float));
        const int n = count < 0 ? 0 : (count > kMaxStemLanes ? kMaxStemLanes : count);
        // A freshly prepared graph lands on the host's first gains without a ramp.
        const int rampFrames = snap.exchange(false, std::memory_order_acq_rel) ? 0 : std::max(1, sample_rate_ / 50);
        for (int i = 0; i < n; ++i) {
            DecodeLane* lane = lanes[i].get();
            if (!lane) continue;
            lane->PullInterleaved(scratch_lane_.data(), frames, channels);
            LinearRamp& ramp = ramps[i];
            ramp.SetTarget(gains[i].load(std::memory_order_relaxed), rampFrames);
            if (ramp.At(0.f)) continue;
            if (ramp.At(1.f)) {
                for (size_t s = 0; s < samples; ++s) {
                    mix[s] += scratch_lane_[s];
                }
            } else if (ramp.Settled()) {
                const float g = ramp.cur;
                for (size_t s = 0; s < samples; ++s) {
                    mix[s] += scratch_lane_[s] * g;
                }
            } else {
                for (int f = 0; f < frames; ++f) {
                    const float g = ramp.Next();
                    const size_t base = static_cast<size_t>(f) * static_cast<size_t>(channels);
                    for (int c = 0; c < channels; ++c) mix[base + c] += scratch_lane_[base + c] * g;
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
            incoming_ramps_[i].Snap(1.f);
        }
        incoming_gain_snap_.store(true, std::memory_order_release);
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

    bool PrepareStems(
        const int* fds,
        const char* const* uris,
        const int64_t* durations_ms,
        int count,
        int64_t start_position_ms,
        const char* logical_uri) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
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

        DspBus::Instance().RequestDiscontinuity();
        prepared_uri_ = logical_uri ? logical_uri : "";
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        transition_complete_.store(false, std::memory_order_release);

        const int n = count < 0 ? 0 : (count > kMaxStemLanes ? kMaxStemLanes : count);
        int64_t max_dur = 0;
        int first_rate = 0;
        bool valid = count > 0 && count <= kMaxStemLanes;
        for (int i = 0; i < n; ++i) {
            const int fd = fds ? fds[i] : -1;
            if (fd < 0) { valid = false; continue; }
            const char* uri = (uris && uris[i]) ? uris[i] : "";
            const int64_t dur = durations_ms ? durations_ms[i] : 0;
            stem_lanes_[i] = NewLaneUnlocked();
            valid = stem_lanes_[i]->Open(fd >= 0 ? ::dup(fd) : -1, uri, dur, start_position_ms) && valid;
            stem_gains_[i].store(1.f, std::memory_order_relaxed);
            int64_t lane_dur = stem_lanes_[i]->DurationMs();
            if (lane_dur <= 0) lane_dur = dur;
            if (lane_dur > max_dur) max_dur = lane_dur;
            if (first_rate <= 0) {
                first_rate = stem_lanes_[i]->SourceSampleRate();
            }
        }
        duration_ms_.store(max_dur < 0 ? 0 : max_dur, std::memory_order_release);
        stem_count_.store(valid ? n : 0, std::memory_order_release);
        failure_.store(valid ? 0 : 1, std::memory_order_release);
        if (!valid) ClearStemsUnlocked();

        desired_sample_rate_ = ChooseOutputRate(first_rate, output_config_);
        if (StreamShapeStaleUnlocked()) {
            CloseStreamUnlocked();
        }
        if (sample_rate_ > 0) {
            for (int i = 0; i < n; ++i) {
                if (stem_lanes_[i]) stem_lanes_[i]->SetOutputRate(sample_rate_);
            }
        }

        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
        NewItemUnlocked(clamped);
        return valid;
    }

    void SetStemGains(const float* linear_gains, int count) {
        ApplyGains(stem_gains_, linear_gains, count, StemCountUnlocked());
        ApplyGains(incoming_stem_gains_, linear_gains, count, IncomingStemCountUnlocked());
    }

    bool PrepareIncomingStems(const int* fds, const char* const* uris, const int64_t* durations_ms,
                              int count, int64_t start_position_ms, const char* logical_uri) {
        std::lock_guard<std::mutex> lock(mutex_);
        std::unique_ptr<DecodeLane> candidates[kMaxStemLanes];
        bool valid = count > 0 && count <= kMaxStemLanes;
        int64_t duration = 0;
        for (int i=0; i<count; ++i) {
            if (i >= kMaxStemLanes) continue;
            candidates[i] = NewLaneUnlocked();
            const bool opened = candidates[i]->Open(fds[i] >= 0 ? ::dup(fds[i]) : -1, uris[i], durations_ms[i], start_position_ms);
            valid = valid && opened;
            if (opened) {
                duration = std::max(duration, candidates[i]->DurationMs());
                candidates[i]->SetOutputRate(sample_rate_);
                candidates[i]->Start();
            }
        }
        if (!valid) return false;
        std::unique_ptr<DecodeLane> retired;
        std::unique_ptr<DecodeLane> retiredStems[kMaxStemLanes];
        {
            RealtimeGate::Write publication(gate_);
            if (variant_swap_active_.load() || xfade_active_.load()) return false;
            retired = std::move(next_);
            for (int i=0; i<kMaxStemLanes; ++i) {
                retiredStems[i] = std::move(incoming_stem_lanes_[i]);
                incoming_stem_lanes_[i] = std::move(candidates[i]);
                incoming_stem_gains_[i].store(1.f);
                incoming_ramps_[i].Snap(1.f);
            }
            incoming_gain_snap_.store(true, std::memory_order_release);
            incoming_duration_ms_ = duration;
            incoming_logical_uri_ = logical_uri ? logical_uri : "";
            next_uri_ = incoming_logical_uri_;
            incoming_stem_count_.store(count, std::memory_order_release);
            has_next_.store(true, std::memory_order_release);
            next_token_.store(token_counter_.fetch_add(1, std::memory_order_relaxed) + 1, std::memory_order_release);
        }
        return true;
    }

    /**
     * §9 queue transition into the pre-opened incoming stem set (Stems mode).
     * [crossfade_ms] > 0: equal-power crossfade now, each song through its own
     * front end; 0: gapless at the end of the current graph (immediately when it
     * has already ended). Raises TransitionComplete, unlike BeginVariantSwap.
     */
    void BeginStemTransition(int64_t crossfade_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
        if (IncomingStemCountUnlocked() <= 0) return;
        if (crossfade_ms <= 0) {
            StartIncomingStemsUnlocked();  // see BeginTransition: a rebuild stops these workers
            stem_gapless_armed_.store(true, std::memory_order_release);
            // Only a graph that has already played out joins here; otherwise the
            // callback joins at the last decoded sample (frame-exact, BN-082).
            const int stemsNow = StemCountUnlocked();
            const bool atEnd = ended_.load(std::memory_order_relaxed) ||
                               (stemsNow == 0 && !primary_) ||
                               (stemsNow > 0 && StemLanesDrained(stemsNow)) ||
                               (stemsNow == 0 && primary_ && primary_->Drained());
            if (atEnd) {
                PromoteRealtime(3);
                if (playing_.load(std::memory_order_relaxed)) StartStemsUnlocked();
            }
            return;
        }
        if (!EnsureStreamLocked()) return;
        const int rate = sample_rate_ > 0 ? sample_rate_ : 48000;
        int64_t frames = (crossfade_ms * rate) / 1000;
        if (frames < 1) frames = 1;
        xfade_total_frames_.store(frames, std::memory_order_release);
        xfade_pos_frames_.store(0, std::memory_order_release);
        DspBus::Instance().PrepareNextFront();  // gate held: front B is clean before it sounds
        StartIncomingStemsUnlocked();
        stem_transition_.store(true, std::memory_order_release);
        variant_swap_active_.store(true, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        if (playing_.load(std::memory_order_acquire) && stream_) {
            stream_->requestStart();
        }
    }

    void BeginVariantSwap(int64_t crossfade_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        RealtimeGate::Write publication(gate_);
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
        if ((next_ && next_->DecodeFailed()) || LanesFailed(incoming_stem_lanes_, IncomingStemCountUnlocked())) { failure_.store(4); AbortTransitionUnlocked(); has_next_.store(false); return; }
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
                stem_ramps_[i] = incoming_ramps_[i];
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
        if (next_->DecodeFailed()) { failure_.store(4); AbortTransitionUnlocked(); has_next_.store(false); return; }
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
        DspBus::Instance().PromoteNext(/*crossfade=*/false, 0);  // gate held: callback idle
        transition_complete_.store(true, std::memory_order_release);
        AdvanceTokenAndPostBoundary(engine_frames_.load(std::memory_order_acquire), false);
    }

    /** Performance mode for the next stream open (R8.6-02). */
    oboe::PerformanceMode WantedPerformanceModeUnlocked() const {
        switch (output_config_.perfMode) {
            case OutputConfig::kPerfLowLatency: return oboe::PerformanceMode::LowLatency;
            case OutputConfig::kPerfPowerSaving: return oboe::PerformanceMode::PowerSaving;
            default:
                // Auto: PowerSaving for plain playback; LowLatency while the click bus
                // (metronome / count-in) is active. Applied only when the stream opens.
                return DspBus::Instance().ClickBusActive() ? oboe::PerformanceMode::LowLatency
                                                           : oboe::PerformanceMode::PowerSaving;
        }
    }

    oboe::AudioFormat WantedFormatUnlocked() const {
        switch (RequestedIntegerBits(output_config_.bitDepth, DeviceApiLevel())) {
            case 16: return oboe::AudioFormat::I16;
            case 24: return oboe::AudioFormat::I24;
            default: return oboe::AudioFormat::Float;
        }
    }

    bool TryOpenStreamUnlocked(int rate, oboe::PerformanceMode perf, oboe::AudioFormat format) {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(perf)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(format)
            ->setChannelCount(kChannelCount)
            ->setSampleRate(rate)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        if (builder.openStream(stream_) != oboe::Result::OK) {
            stream_.reset();
            return false;
        }
        return true;
    }

    /**
     * mutex_ held. Starts the stream; a stream that is already running counts as started (BN-216).
     * After the queue's last natural end the transport stops but the stream keeps running, and
     * AAudio rejects a second requestStart with ERROR_INVALID_STATE (-895): Play then latched
     * OUTPUT_STREAM ("Playback failed") instead of playing.
     */
    bool RequestStartLocked() {
        if (!stream_) return true;
        if (stream_->requestStart() == oboe::Result::OK) return true;
        const oboe::StreamState state = stream_->getState();
        return state == oboe::StreamState::Started || state == oboe::StreamState::Starting;
    }

    bool EnsureStreamLocked() {
        if (stream_) return true;

        const oboe::PerformanceMode perf = WantedPerformanceModeUnlocked();
        const oboe::AudioFormat format = WantedFormatUnlocked();
        // §8.6: requested rate, then the closest other listed rate, then the device default.
        bool opened = TryOpenStreamUnlocked(desired_sample_rate_, perf, format);
        if (!opened) {
            const int alternate = AlternateRate(desired_sample_rate_, output_config_);
            if (alternate > 0) opened = TryOpenStreamUnlocked(alternate, perf, format);
        }
        if (!opened) opened = TryOpenStreamUnlocked(oboe::kUnspecified, perf, format);
        if (!opened && format != oboe::AudioFormat::Float) {
            opened = TryOpenStreamUnlocked(oboe::kUnspecified, perf, oboe::AudioFormat::Float);
        }
        if (!opened) {
            failure_.store(3, std::memory_order_release);
            return false;
        }
        // §8.3a: the new stream's frame 0 is the engine frame counter now (its callback has
        // not run yet), so event frames map into its timestamps.
        stream_frame_base_.store(engine_frames_.load(std::memory_order_acquire), std::memory_order_release);
        stream_requested_rate_ = desired_sample_rate_;
        stream_requested_perf_ = perf;
        stream_shape_ = output_config_;
        sample_rate_ = stream_->getSampleRate() > 0 ? stream_->getSampleRate() : desired_sample_rate_;
        channel_count_ = stream_->getChannelCount() > 0 ? stream_->getChannelCount() : kChannelCount;
        // Read back what was actually negotiated; convert only to that format.
        stream_bits_ = IntegerBitsOf(stream_->getFormat());
        stream_bytes_per_sample_ = stream_bits_ == 16 ? 2u : (stream_bits_ == 24 ? 3u : 4u);
        stream_perf_ = stream_->getPerformanceMode();
        const int burst = stream_->getFramesPerBurst();
        int buffer = RoundBufferFrames(output_config_.bufferFrames, burst, stream_->getBufferCapacityInFrames());
        if (buffer == 0 && stream_perf_ == oboe::PerformanceMode::LowLatency && burst > 0) {
            buffer = RoundBufferFrames(2 * burst, burst, stream_->getBufferCapacityInFrames());
        }
        if (buffer > 0) stream_->setBufferSizeInFrames(buffer);
        info_rate_.store(sample_rate_, std::memory_order_release);
        info_bits_.store(stream_bits_, std::memory_order_release);
        info_burst_.store(burst, std::memory_order_release);
        info_buffer_.store(stream_->getBufferSizeInFrames(), std::memory_order_release);
        info_capacity_.store(stream_->getBufferCapacityInFrames(), std::memory_order_release);
        info_perf_.store(stream_perf_ == oboe::PerformanceMode::LowLatency ? 1
                         : (stream_perf_ == oboe::PerformanceMode::PowerSaving ? 2 : 0),
                         std::memory_order_release);
        DspBus::Instance().SetDeliveredIntegerBits(stream_bits_);
        if (streams_opened_++ > 0) {
            PostEvent(TransportEventType::StreamReopened, engine_frames_.load(std::memory_order_acquire),
                      current_token_.load(std::memory_order_acquire), sample_rate_);
        }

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
        convert_scratch_.assign(static_cast<size_t>(kRenderChunk) * static_cast<size_t>(channel_count_), 0.0f);
        return true;
    }

    /**
     * At a prepare (explicit track selection, a discontinuity): the open stream no
     * longer matches the rate chosen for the new source or the configured shape.
     */
    bool StreamShapeStaleUnlocked() const {
        if (!stream_) return false;
        return stream_requested_rate_ != desired_sample_rate_ || !output_config_.SameStreamShape(stream_shape_);
    }

    /** Source rate of the current graph (primary lane or first stem), 0 when unknown. */
    int CurrentSourceRateUnlocked() const {
        if (has_primary_.load(std::memory_order_acquire) && primary_) return primary_->SourceSampleRate();
        for (int i = 0; i < StemCountUnlocked(); ++i) {
            if (stem_lanes_[i]) return stem_lanes_[i]->SourceSampleRate();
        }
        return 0;
    }

    /** True when a stopped/paused stream should reopen before the next start (R8.6-06). */
    bool StreamNeedsReopenUnlocked() const {
        if (!stream_) return false;
        if (ChooseOutputRate(CurrentSourceRateUnlocked(), output_config_) != stream_requested_rate_) return true;
        if (!output_config_.SameStreamShape(stream_shape_)) return true;  // deferred ConfigureOutput
        // Compare with what was requested, not granted: a device that grants None
        // (shared AAudio, OpenSL ES on API 26) must not reopen on every resume.
        return output_config_.perfMode == OutputConfig::kPerfAuto &&
               WantedPerformanceModeUnlocked() != stream_requested_perf_;
    }

    LaneResampler::Quality LaneQualityUnlocked() const {
        switch (output_config_.resamplerQuality) {
            case 0: return LaneResampler::Quality::Fast;
            case 2: return LaneResampler::Quality::Audiophile;
            default: return LaneResampler::Quality::Balanced;
        }
    }

    /** New decode lane carrying the configured resampler quality (R8.6-08). */
    std::unique_ptr<DecodeLane> NewLaneUnlocked() const {
        auto lane = std::make_unique<DecodeLane>();
        lane->SetResamplerQuality(LaneQualityUnlocked());
        return lane;
    }

    void ApplyLaneQualityUnlocked() {
        const LaneResampler::Quality q = LaneQualityUnlocked();
        if (primary_) primary_->SetResamplerQuality(q);
        if (next_) next_->SetResamplerQuality(q);
        for (int i = 0; i < kMaxStemLanes; ++i) {
            if (stem_lanes_[i]) stem_lanes_[i]->SetResamplerQuality(q);
            if (incoming_stem_lanes_[i]) incoming_stem_lanes_[i]->SetResamplerQuality(q);
        }
    }

public:
    /**
     * §19.4 / §8.6 output configuration. Resampler quality goes to every lane at
     * once. A change to the stream shape (perf mode, format, buffer, rate policy)
     * never reopens the stream mid-play (R8.6-06, R8.6-02): it is adopted at the
     * next discontinuity, i.e. a prepare or a start from stopped/paused (BN-036).
     */
    void ConfigureOutput(const OutputConfig& cfg) {
        std::lock_guard<std::mutex> lock(mutex_);
        OutputConfig next = cfg;
        if (next.supportedRateCount < 0) next.supportedRateCount = 0;
        if (next.supportedRateCount > OutputConfig::kMaxRates) next.supportedRateCount = OutputConfig::kMaxRates;
        const bool quality = next.resamplerQuality != output_config_.resamplerQuality;
        output_config_ = next;
        if (quality) {
            // Lanes serialize this with their own decode worker; the callback never
            // touches a resampler, so no realtime gate is needed (or wanted: a worker
            // waiting for ring space must not be starved of the consumer).
            ApplyLaneQualityUnlocked();
        }
    }

    /** {rate, integer bits (0 = float), framesPerBurst, bufferFrames, capacity, perf}. */
    void GetOutputInfo(int32_t* out) const {
        out[0] = info_rate_.load(std::memory_order_acquire);
        out[1] = info_bits_.load(std::memory_order_acquire);
        out[2] = info_burst_.load(std::memory_order_acquire);
        out[3] = info_buffer_.load(std::memory_order_acquire);
        out[4] = info_capacity_.load(std::memory_order_acquire);
        out[5] = info_perf_.load(std::memory_order_acquire);
    }

    bool TakeRouteLost() { return route_lost_.exchange(false, std::memory_order_acq_rel); }

    /**
     * Oboe error thread (never the data callback). A disconnected route is rebuilt
     * on the maintenance thread with the current policy and transport state
     * (§8.3b StreamDisconnected, §8.6 route change); Kotlin re-resolves the profile
     * after observing the route-lost flag.
     */
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override {
        // Oboe has already closed [stream]; any fatal error would otherwise leave the
        // engine "playing" into a dead stream, so every one is rebuilt. Only a
        // disconnect means the route changed.
        if (error == oboe::Result::ErrorDisconnected) route_lost_.store(true, std::memory_order_release);
        PostEvent(TransportEventType::StreamDisconnected, engine_frames_.load(std::memory_order_acquire),
                  current_token_.load(std::memory_order_acquire), static_cast<int64_t>(error));
        failed_stream_.store(stream, std::memory_order_release);
        rebuild_requested_.store(true, std::memory_order_release);
    }

private:
    void CloseStreamUnlocked() {
        if (stream_) {
            stream_->stop();
            stream_->close();
            stream_.reset();
        }
    }

    static constexpr int32_t kChannelCount = 2;

    mutable std::mutex mutex_;
    mutable RealtimeGate gate_;
    std::atomic<int> promotion_{0}, failure_{0};
    std::unique_ptr<DecodeLane> retired_primary_, retired_stems_[kMaxStemLanes];
    std::atomic<bool> retirement_pending_{false};
    std::atomic<bool> buffering_{false}, maintenance_run_{true};
    std::thread maintenance_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::unique_ptr<DecodeLane> primary_;
    std::unique_ptr<DecodeLane> next_;
    std::unique_ptr<DecodeLane> stem_lanes_[kMaxStemLanes];
    std::atomic<float> stem_gains_[kMaxStemLanes];
    std::atomic<int> stem_count_{0};
    std::unique_ptr<DecodeLane> incoming_stem_lanes_[kMaxStemLanes];
    std::atomic<float> incoming_stem_gains_[kMaxStemLanes];
    // Callback-owned gain ramps (targets are the atomics above).
    LinearRamp stem_ramps_[kMaxStemLanes];
    LinearRamp incoming_ramps_[kMaxStemLanes];
    std::atomic<bool> stem_gain_snap_{true}, incoming_gain_snap_{true};
    std::atomic<int> incoming_stem_count_{0};
    std::string incoming_logical_uri_;
    int64_t incoming_duration_ms_ = 0;
    PublishedText prepared_uri_;
    PublishedText next_uri_;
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
    // Queue transition into incoming stems: crossfading (with variant_swap_active_)
    // or armed for the end of the current graph.
    std::atomic<bool> stem_transition_{false};
    std::atomic<bool> stem_gapless_armed_{false};
    std::atomic<int64_t> xfade_total_frames_{0};
    std::atomic<int64_t> xfade_pos_frames_{0};
    std::atomic<bool> transition_complete_{false};

    // §8.3b transport events. rt_events_ has one producer, the render path (callback or
    // offline harness); control threads post to ctl_events_. Fixed storage: no allocation.
    TransportEventRing<512> rt_events_;
    ControlEventQueue<128> ctl_events_;
    std::mutex drain_mutex_;
    std::atomic<int64_t> event_seq_{0};
    std::atomic<int64_t> engine_frames_{0};       // output frames rendered so far (published)
    std::atomic<int64_t> stream_frame_base_{0};   // engine frame at which the open stream started
    std::atomic<int64_t> token_counter_{0}, current_token_{0}, next_token_{0};
    int streams_opened_ = 0;                      // mutex_
    // Render-thread only:
    int64_t render_frame_ = 0;
    int chunk_out_frames_ = 0, chunk_src_frames_ = 0;
    bool chunk_underran_ = false, in_underrun_ = false, count_in_running_ = false;
    int underrun_lane_ = 0;
    int64_t underrun_frames_ = 0;

    LatestValue<LoopCommand> loop_mailbox_;
    std::atomic<bool> loop_on_{false};
    std::atomic<int64_t> loop_start_ms_{0};
    std::atomic<int64_t> loop_end_ms_{0};
    std::atomic<int64_t> loop_wrap_count_{0};
    std::atomic<int64_t> wrap_captured_frames_{0};
    // Pre-sized so the realtime callback never allocates: 5 ms × 2 ch at twice the
    // 192 kHz engine cap (R8.6-04), so even an unconstrained device rate fits.
    std::vector<float> wrap_buf_ = std::vector<float>(4096, 0.f);

    int32_t sample_rate_ = 48000;
    int32_t desired_sample_rate_ = 48000;
    int32_t stream_requested_rate_ = 0;
    OutputConfig output_config_{};
    OutputConfig stream_shape_{};          // output_config_ the open stream was built from
    int stream_bits_ = 0;                 // delivered integer bits, 0 = float
    size_t stream_bytes_per_sample_ = sizeof(float);
    oboe::PerformanceMode stream_perf_ = oboe::PerformanceMode::None;            // granted
    oboe::PerformanceMode stream_requested_perf_ = oboe::PerformanceMode::None;  // requested
    std::vector<float> convert_scratch_ = std::vector<float>(kRenderChunk * kChannelCount, 0.f);
    std::atomic<int32_t> info_rate_{0}, info_bits_{0}, info_burst_{0}, info_buffer_{0}, info_capacity_{0}, info_perf_{0};
    std::atomic<bool> route_lost_{false}, rebuild_requested_{false};
    std::atomic<oboe::AudioStream*> failed_stream_{nullptr};  // compared only, never dereferenced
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

Engine::Engine() : impl_(new Impl()) {}

Engine::Impl& Engine::impl() {
    return *impl_;
}

Engine::~Engine() {
    delete impl_;
    impl_ = nullptr;
}

void Engine::Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    impl().Prepare(uri, duration_ms, start_position_ms);
}

bool Engine::PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    return impl().PrepareFd(fd, uri, duration_ms, start_position_ms);
}

bool Engine::PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    return impl().PrepareNextFd(fd, uri, duration_ms, start_position_ms);
}

void Engine::BeginTransition(int64_t crossfade_ms) {
    impl().BeginTransition(crossfade_ms);
}

void Engine::CancelNext() {
    impl().CancelNext();
}

void Engine::StallNextLaneForTest(bool stalled) { impl().StallNextLaneForTest(stalled); }

bool Engine::PromoteNextNow() { return impl().PromoteNextNow(); }
void Engine::SetWindowEndMs(int64_t end_ms) { impl().SetWindowEndMs(end_ms); }
void Engine::SetNextWindowEndMs(int64_t end_ms) { impl().SetNextWindowEndMs(end_ms); }

void Engine::ConfigureOutput(const OutputConfig& config) { impl().ConfigureOutput(config); }
void Engine::GetOutputInfo(int32_t* out) const { impl_->GetOutputInfo(out); }
bool Engine::TakeRouteLost() { return impl().TakeRouteLost(); }

int Engine::RenderOffline(float* out, int frames) { return impl().RenderOffline(out, frames); }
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
int Engine::FailureCode() const { return impl_->FailureCode(); }
bool Engine::IsBuffering() const { return impl_->IsBuffering(); }
bool Engine::Ended() const {
    return const_cast<Engine*>(this)->impl().Ended();
}
std::string Engine::PreparedUri() const {
    return const_cast<Engine*>(this)->impl().PreparedUri();
}
bool Engine::HasNextPrepared() const {
    return const_cast<Engine*>(this)->impl().HasNextPrepared();
}
std::string Engine::NextUri() const {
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

bool Engine::PrepareStems(
    const int* fds,
    const char* const* uris,
    const int64_t* durations_ms,
    int count,
    int64_t start_position_ms,
    const char* logical_uri) {
    return impl().PrepareStems(fds, uris, durations_ms, count, start_position_ms, logical_uri);
}

bool Engine::PrepareIncomingStems(
    const int* fds,
    const char* const* uris,
    const int64_t* durations_ms,
    int count,
    int64_t start_position_ms,
    const char* logical_uri) {
    return impl().PrepareIncomingStems(fds, uris, durations_ms, count, start_position_ms, logical_uri);
}

void Engine::BeginStemTransition(int64_t crossfade_ms) {
    impl().BeginStemTransition(crossfade_ms);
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

int Engine::DrainTransportEvents(TransportEvent* out, int max) {
    if (out == nullptr || max <= 0) return 0;
    return impl().DrainEvents(out, max);
}
int64_t Engine::CurrentItemToken() const { return impl_->CurrentItemToken(); }
int64_t Engine::NextItemToken() const { return impl_->NextItemToken(); }
uint64_t Engine::DroppedTransportEvents() { return impl().DroppedEvents(); }

}  // namespace trackforge
