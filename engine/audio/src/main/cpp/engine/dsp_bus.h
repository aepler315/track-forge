#pragma once

#include "dsp_biquad.h"
#include "dsp_reverb.h"
#include "dsp_stretch.h"
#include "realtime_handoff.h"

#include <atomic>
#include <cstdint>
#include <vector>

namespace trackforge {

/** Snapshot of DSP parameters. Applied at buffer boundaries with gain smoothing. */
struct DspParams {
    float trimDb = 0.f;           // per-song trim, pre-RG (§11)
    float rgGainDb = 0.f;         // resolved ReplayGain/R128 (0 = unity / off)
    float rgPeak = 0.f;           // linear peak for clip protection; ≤0 means unknown (R8.8-03)
    float rgPreampDb = 0.f;       // always applied with RG path
    bool clipProtection = true;

    // Time-stretch / pitch (§8.5) — post-RG, pre-EQ.
    StretchParams stretch{};

    bool eqEnabled = false;
    float eqPreampDb = 0.f;
    static constexpr int kMaxEqBands = 16;
    EqBandParams eqBands[kMaxEqBands]{};
    int eqBandCount = 0;

    // Plate reverb (§8.1 / §12) — post-EQ, pre-spatial.
    ReverbParams reverb{};

    bool limiterOn = true;
    float limiterCeilingDb = -0.5f;
    float limiterLookaheadMs = 5.f;

    bool ditherOn = true;
    /**
     * Requested output bit depth from the host (0 auto, 16, 24, 32 = float).
     * Dither follows the format the stream actually delivers (R8.6-07), which the
     * engine reports through [DspBus::SetDeliveredIntegerBits].
     */
    int outputBitDepth = 0;

    /** Output gain (R8.1-09): ≤ unity, after the metronome sum. */
    float masterVolume = 1.f;  // linear
    int sampleRate = 48000;

    // Spatial (§12 output profile): width → balance → mono, after reverb.
    float balance = 0.f;   // -1 left … +1 right
    float width = 1.f;     // 0 mono mid … 1 normal … 2 wide
    bool mono = false;
    /** 0 both, 1 left, 2 right (§11). Applied after trim, before RG (R8.1-05). */
    int channelIso = 0;

    // Metronome / count-in (§8.7) — mixed after the limiter through its own soft clipper.
    bool metroOn = false;
    float metroBpm = 120.f;
    int metroNum = 4;
    int metroDen = 4;
    int64_t metroOffsetMs = 0;
    float metroGain = 0.8f;
    int countInBeats = 0;
};

/** Linear parameter ramp with an exact landing on the target (§8.3 smoothing). */
struct LinearRamp {
    float cur = 0.f;
    float target = 0.f;
    float step = 0.f;
    int remaining = 0;

    void Snap(float v) {
        cur = target = v;
        step = 0.f;
        remaining = 0;
    }
    void SetTarget(float t, int samples) {
        if (t == target) return;
        target = t;
        if (samples <= 1 || cur == t) {
            cur = t;
            remaining = 0;
            step = 0.f;
            return;
        }
        step = (t - cur) / static_cast<float>(samples);
        remaining = samples;
    }
    float Next() {
        if (remaining > 0) {
            if (--remaining == 0) cur = target;
            else cur += step;
        }
        return cur;
    }
    bool Settled() const { return remaining == 0; }
    /** Settled exactly on [v]: the stage it drives can be hard-bypassed. */
    bool At(float v) const { return remaining == 0 && cur == v; }
};

/**
 * §8.1 bus, v1.1 order:
 *   front end:    trim → channel isolation → RG+preamp (clip-protected) → stretch
 *   shared chain: EQ+preamp → reverb → width → balance → mono → lookahead limiter
 *                 → metronome (own soft clipper) → output gain → final safety clip
 *                 → TPDF dither (integer output only)
 *
 * Every user-facing continuous parameter ramps linearly over 20 ms; stages that
 * reach identity hard-bypass (R8.1-06) and a fully settled unity chain is a
 * bit-exact memcpy (§21.3).
 *
 * RT-safe: Process never allocates or locks. Rate-dependent limiter buffers are
 * sized for the 192 kHz cap at construction (R8.3-03, R8.8-05).
 */
class DspBus {
public:
    static DspBus& Instance();

    DspBus(const DspBus&) = delete;
    DspBus& operator=(const DspBus&) = delete;

    /** Host thread: publish parameters; applied at the next SourceFramesFor(). */
    void Configure(const DspParams& params);

    /** Host thread: sample-rate change only (e.g. Oboe stream open). */
    void SetSampleRate(int sampleRate);
    void RequestDiscontinuity() { discontinuity_.store(true, std::memory_order_release); }

    /**
     * Host thread: integer bits the stream actually delivers (16/24/32), or 0 for
     * float output. TPDF dither runs only for delivered integer formats (R8.6-07).
     */
    void SetDeliveredIntegerBits(int bits) { deliveredBits_.store(bits, std::memory_order_release); }

    /** Host thread: practice overlay (isolation + metronome + count-in). */
    void SetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                            int64_t offsetMs, float gain, int countInBeats);

    /** Oboe callback: source-time at the start of this output buffer. */
    void SetSourceTimeMs(int64_t sourceMs);

    bool CountInActive() const;

    /** Metronome or count-in enabled (drives Auto performance mode, R8.6-02). */
    bool ClickBusActive() const { return publishedClick_.load(std::memory_order_acquire); }

    /**
     * How many interleaved source frames to pull for [outFrames] of output.
     * Equals outFrames when stretch is inactive (1.0× / 0 semis).
     * Also applies any pending configuration (buffer boundary).
     */
    int SourceFramesFor(int outFrames);

    /**
     * Oboe callback path.
     * [inFrames] must match SourceFramesFor(outFrames) when stretch is active.
     * When unity and inFrames==outFrames, bit-exact copy (§21.3).
     */
    void Process(const float* in, int inFrames, float* out, int outFrames, int channels);

    /** Convenience 1:1 process (null tests / no stretch). */
    void Process(const float* in, float* out, int frames, int channels) {
        Process(in, frames, out, frames, channels);
    }

    /** True when the configured chain is identity (Process is a pure memcpy once settled). */
    bool IsUnity() const;

    bool StretchActive() const { return stretch_.IsActive(); }

    /** Limiter lookahead in frames at the current rate (latency model, §8.3a). */
    int LimiterDelayFrames() const { return limDelayFrames_; }

    DspBus();

    /** Engine-rate cap (R8.6-04); rate-dependent buffers are sized for it. */
    static constexpr int kMaxSampleRate = 192000;
    /** Longest supported limiter lookahead. */
    static constexpr float kMaxLookaheadMs = 100.f;

private:
    struct Overlay { int iso; bool on; float bpm; int num, den; int64_t offset; float gain; int beats; };
    std::atomic<bool> discontinuity_{false};
    std::atomic<int> deliveredBits_{0};
    LatestValue<DspParams> pending_;
    LatestValue<Overlay> overlay_;
    std::atomic<bool> publishedUnity_{false}, publishedCountIn_{false}, publishedClick_{false};
    void ApplyPending();
    void ApplyConfig(const DspParams& params, bool snap);
    void ApplyOverlay(int channelIso, bool metroOn, float bpm, int num, int den, int64_t offsetMs, float gain, int countInBeats);
    void SetIsoTargets(int iso, int samples);
    bool CalculateUnity() const;
    bool RampsSettled() const;
    int RampSamples() const;
    void RetargetEq(bool snap);
    void RebuildLimiterDelay();
    void ClearLimiter();
    void ProcessPostStretch(float* io, int frames, int channels);
    void MixMetronome(float* io, int frames, int channels, int64_t sourceStartMs, bool countIn);
    void ProcessLimiter(float* io, int frames, int channels);
    void ProcessDither(float* io, int frames, int channels, int bits);
    static float DbToLin(float db);

    DspParams params_{};
    bool targetUnity_ = true;
    int appliedBits_ = 0;  // delivered integer bits the unity decision last saw

    // Front end (per source frame).
    LinearRamp preGain_;   // trim × clip-protected RG/preamp
    LinearRamp isoL_, isoR_;

    TimeStretchStage stretch_;
    std::vector<float> stretchWork_;  // post-gain / pre-stretch buffer

    // EQ: one ramped stereo section per band slot (slot i = host band i).
    RampedStereoBiquad eq_[DspParams::kMaxEqBands];
    LinearRamp eqPre_;

    PlateReverb reverb_;

    // Spatial.
    LinearRamp width_, balL_, balR_, mono_;

    // Output gain + ceiling.
    LinearRamp outGain_;
    LinearRamp ceiling_;

    // Sliding-window-max lookahead limiter, preallocated for the rate cap.
    std::vector<float> limDelay_;    // interleaved stereo history
    std::vector<float> limGainRing_; // release-smoothed gain history (box filter)
    std::vector<int64_t> limDqIdx_;  // monotonic deque of window peaks
    std::vector<float> limDqVal_;
    int limDqHead_ = 0, limDqSize_ = 0;
    int limDelayFrames_ = 0;
    int64_t limPos_ = 0;
    double limGainSum_ = 0.0;
    int limNonUnity_ = 0;
    float limRelGain_ = 1.f;

    // TPDF PRNG
    uint32_t rng_ = 0xA341316Cu;

    int64_t source_time_ms_ = 0;
    int64_t count_in_playhead_ms_ = 0;
    int count_in_beats_left_ = 0;
    int last_count_in_beat_ = -1;
};

// C API used by existing call sites / null tests.
void DspProcessUnity(const float* in, float* out, int frames, int channels);
void DspProcessBus(const float* in, float* out, int frames, int channels);
void DspProcessBus(const float* in, int inFrames, float* out, int outFrames, int channels);
int DspSourceFramesFor(int outFrames);

}  // namespace trackforge
