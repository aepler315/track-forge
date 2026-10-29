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
    float rgPeak = 1.f;           // linear peak for clip protection; ≤0 means unknown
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
    /** 16 → TPDF + quantize; 24/32 → no dither. 0 = auto (treat as 32-float). */
    int outputBitDepth = 0;

    float masterVolume = 1.f;  // linear
    int sampleRate = 48000;

    // Spatial (§12 output profile): applied after reverb, before limiter.
    float balance = 0.f;   // -1 left … +1 right
    float width = 1.f;     // 0 mono mid … 1 normal … 2 wide
    bool mono = false;
    /** 0 both, 1 left, 2 right (§11). */
    int channelIso = 0;

    // Metronome / count-in (§8.7) — mixed after spatial, before limiter.
    bool metroOn = false;
    float metroBpm = 120.f;
    int metroNum = 4;
    int metroDen = 4;
    int64_t metroOffsetMs = 0;
    float metroGain = 0.8f;
    int countInBeats = 0;
};

/**
 * §8.1 bus stages used for M1:
 *   trim → RG+preamp (clip-protect) → stretch → EQ+preamp →
 *   reverb → spatial → master → lookahead limiter → TPDF dither
 *
 * RT-safe: Process never allocates or locks. Configure may allocate (call from
 * non-RT when sample rate / lookahead changes).
 */
class DspBus {
public:
    static DspBus& Instance();

    DspBus(const DspBus&) = delete;
    DspBus& operator=(const DspBus&) = delete;

    /** Host thread: replace parameters; rebuilds EQ coeffs / limiter delay if needed. */
    void Configure(const DspParams& params);

    /** Host thread: sample-rate change only (e.g. Oboe stream open). */
    void SetSampleRate(int sampleRate);
    void RequestDiscontinuity() { discontinuity_.store(true, std::memory_order_release); }

    /** Host thread: practice overlay (isolation + metronome + count-in). */
    void SetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                            int64_t offsetMs, float gain, int countInBeats);

    /** Oboe callback: source-time at the start of this output buffer. */
    void SetSourceTimeMs(int64_t sourceMs);

    bool CountInActive() const;

    /**
     * How many interleaved source frames to pull for [outFrames] of output.
     * Equals outFrames when stretch is inactive (1.0× / 0 semis).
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

    /** True when Process is a pure memcpy (null-test / unity). */
    bool IsUnity() const;

    bool StretchActive() const { return stretch_.IsActive(); }

    DspBus();

private:
    struct Overlay { int iso; bool on; float bpm; int num, den; int64_t offset; float gain; int beats; };
    std::atomic<bool> discontinuity_{false};
    LatestValue<DspParams> pending_;
    LatestValue<Overlay> overlay_;
    std::atomic<bool> publishedUnity_{false}, publishedCountIn_{false};
    void ApplyPending();
    void ApplyConfig(const DspParams& params);
    void ApplyOverlay(int channelIso, bool metroOn, float bpm, int num, int den, int64_t offsetMs, float gain, int countInBeats);
    bool CalculateUnity() const;
    void RebuildEq();
    void RebuildLimiterDelay();
    void ProcessPostStretch(float* io, int frames, int channels);
    void MixMetronome(float* io, int frames, int channels, int64_t sourceStartMs, bool countIn);
    void ProcessLimiter(float* io, int frames, int channels);
    void ProcessDither(float* io, int frames, int channels);
    static float DbToLin(float db);

    DspParams params_{};
    bool unity_ = true;

    // Gain stages (smoothed toward targets each Process call).
    float targetGain_ = 1.f;   // trim * rg * preamps * master * clip scale
    float smoothGain_ = 1.f;

    TimeStretchStage stretch_;
    std::vector<float> stretchWork_;  // post-gain / pre-stretch buffer

    // EQ: per-channel cascade of up to 16 biquads.
    Biquad eqL_[DspParams::kMaxEqBands];
    Biquad eqR_[DspParams::kMaxEqBands];
    int activeEqBands_ = 0;
    float eqPreampLin_ = 1.f;

    PlateReverb reverb_;

    // Lookahead limiter: delay buffer of interleaved float.
    std::vector<float> limDelay_;
    int limDelayFrames_ = 0;
    int limWrite_ = 0;
    float limEnv_ = 0.f;
    float limGain_ = 1.f;
    float limCeilingLin_ = DbToLin(-0.5f);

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
