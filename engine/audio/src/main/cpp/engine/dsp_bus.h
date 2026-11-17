#pragma once

#include "dsp_biquad.h"
#include "dsp_dither.h"
#include "dsp_ramp.h"
#include "dsp_reverb.h"
#include "dsp_stretch.h"
#include "realtime_handoff.h"
#include "spectrum_tap.h"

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
    /**
     * R12-15 structural EQ change counter. The host bumps it for A/B, preset swap,
     * profile swap, EQ on/off, band add/remove or band type change; a snapshot whose
     * value differs from the last one crossfades from the old EQ chain to the new
     * one over 20 ms instead of ramping coefficients. Monotonic, so a swap survives
     * mailbox coalescing.
     */
    uint32_t eqSwapGen = 0;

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

/**
 * §8.1 per-song front end: trim → channel isolation → RG+preamp (clip-protected)
 * → time-stretch / pitch. The bus owns two (A/B) so a song crossfade runs each
 * song through its own trim, ReplayGain and tempo (R8.1-01); both feed the one
 * shared EQ-through-dither chain. Process never allocates.
 */
class SongFrontEnd {
public:
    SongFrontEnd();
    /** Off the callback: (re)build the stretch planner for [sampleRate]. */
    void SetSampleRate(int sampleRate);
    /** Per-track parameters; [rampSamples] 0 = step (snap). Iso is set separately. */
    void Apply(const DspParams& p, int rampSamples);
    /**
     * R8.3-02 gapless boundary: step the per-track gain to [p] at source frame
     * [frame] of the next Process (≤0 = now). Tempo/pitch changes apply at the
     * start of that buffer.
     */
    void ScheduleStep(const DspParams& p, int frame);
    void SetIso(int iso, int rampSamples);
    /** Clear stretch history (§8.10 discontinuity / Stop, on the callback). */
    void Reset();
    /**
     * Off the callback only (R8.1-01): return a released front to a clean spare:
     * stretch history cleared, gains and isolation at unity, no pending step.
     */
    void Clear();
    int SourceFramesFor(int outFrames) { return stretch_.SourceFramesFor(outFrames); }
    void Process(const float* in, int inFrames, float* out, int outFrames, int channels);
    bool TargetUnity() const;
    bool Settled() const;
    bool StretchActive() const { return stretch_.IsActive(); }
    const DspParams& Params() const { return params_; }
    float GainTarget() const { return stepPending_ ? stepGain_ : preGain_.target; }

    static float ResolveGain(const DspParams& p);

private:
    DspParams params_{};
    LinearRamp preGain_;  // trim × clip-protected RG/preamp
    LinearRamp isoL_, isoR_;
    TimeStretchStage stretch_;
    std::vector<float> work_;  // post-gain / pre-stretch buffer
    int sampleRate_ = 48000;
    bool stepPending_ = false;
    int stepFrame_ = 0;
    float stepGain_ = 1.f;
};

/**
 * §8.1 bus, v1.1 order:
 *   front end A/B: trim → channel isolation → RG+preamp (clip-protected) → stretch
 *                 (two SongFrontEnds; a song crossfade sums them equal-power)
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
    /** §8.10 user jump / hard skip: stretch reset, limiter cleared, reverb flushed (30 ms), EQ kept. */
    void RequestDiscontinuity() { discontinuity_.store(true, std::memory_order_release); }
    /** §8.10 Stop: stretch, limiter, reverb and EQ state all cleared. */
    void RequestStop() { stop_.store(true, std::memory_order_release); }

    /**
     * Host thread: integer bits the stream actually delivers (16/24/32), or 0 for
     * float output. TPDF dither runs only for delivered integer formats (R8.6-07).
     */
    void SetDeliveredIntegerBits(int bits) { deliveredBits_.store(bits, std::memory_order_release); }

    /**
     * Host thread: reseed the TPDF dither (R21.3-01 seedable dither for the offline
     * harness). Taken at the next buffer boundary; 0 selects the default seed.
     */
    void SeedDither(uint32_t seed) {
        pendingDitherSeed_.store(seed != 0u ? seed : TpdfDither::kDefaultSeed, std::memory_order_release);
    }

    /** Host thread: practice overlay (isolation + metronome + count-in). */
    void SetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                            int64_t offsetMs, float gain, int countInBeats);

    /** Oboe callback: source-time at the start of this output buffer. */
    void SetSourceTimeMs(int64_t sourceMs);

    bool CountInActive() const;

    /**
     * R8.1-07 / R12-04 spectrum tap (BN-213): fed by the callback after EQ, reverb and spatial,
     * before the limiter, metronome and output gain, only while a consumer has enabled it.
     */
    SpectrumTap& Spectrum() { return spectrum_; }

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

    bool StretchActive() const { return fronts_[active_].StretchActive(); }

    // --- Dual front end (§8.1 R8.1-01, crossfade-dual-bus) -----------------

    /**
     * Host thread: per-track parameters (trim, RG, clip protection, tempo/pitch)
     * for the song that follows. Used by the next crossfade (front B) or stepped in
     * at the gapless boundary (R8.3-02). Shared-chain fields are ignored.
     */
    void ConfigureNext(const DspParams& params) {
        // Stamped with the cancel generation it follows, so a ConfigureNext that a
        // later CancelNext overtook (both pending at one buffer boundary) is dropped.
        pendingNext_.Publish(NextMsg{params, cancelGen_.load(std::memory_order_acquire)});
    }
    /** Host thread: the prepared next song was dropped; forget its parameters. */
    void CancelNext() { cancelGen_.fetch_add(1u, std::memory_order_acq_rel); }
    /**
     * Callback: source frames front B needs for [outFrames]. Without a
     * ConfigureNext, front B inherits the current song's front-end parameters.
     */
    int SourceFramesForNext(int outFrames);
    /** Callback: run one front end only (0 = current song, 1 = next). */
    void ProcessFront(int slot, const float* in, int inFrames, float* out, int outFrames, int channels);
    /** Callback: the shared chain (EQ ... dither) on the summed front-end output. */
    void ProcessShared(float* io, int frames, int channels) { ProcessPostStretch(io, frames, channels); }
    /**
     * Callback (or a control thread holding the engine's realtime gate): the next
     * song became current. [crossfade] true swaps to front B (the outgoing front is
     * cleared as the spare); false (gapless / hard skip) steps the current front to
     * the next song's parameters at source frame [splitFrame].
     */
    void PromoteNext(bool crossfade, int splitFrame);
    bool NextConfigured() const { return nextConfigured_; }
    /** Front-end gain target of slot 0 (current) / 1 (next), for tests. */
    float FrontGain(int slot) const { return fronts_[slot == 0 ? active_ : next_].GainTarget(); }

    /**
     * R8.1-01 spare front. The bus owns three front ends: current, next and a
     * spare. When a crossfade promotes (or a crossfade is cancelled) the callback
     * only swaps roles: the released front is marked dirty and a pre-cleared one
     * becomes front B. Dirty fronts are cleared off the callback by
     * [ServiceSpareFronts]; the dirty flag is the lock-free handoff (callback sets
     * it with release, the clearing thread clears it with release after the work).
     */
    bool HasDirtyFront() const;
    /**
     * Non-realtime thread: clear every dirty front. Callers serialize with each
     * other and with SetSampleRate (the engine holds its control mutex). Returns
     * how many fronts were cleared.
     */
    int ServiceSpareFronts();
    /**
     * Control thread, callback excluded (engine gate held), before a crossfade
     * starts: clear every dirty front here if the maintenance thread has not yet
     * (back-to-back transitions). The spare is included: a cancel still waiting in
     * the mailbox rotates it into front B at the next buffer.
     */
    void PrepareNextFront();
    /** Callback needed front B while it was still dirty (rendered silent). Diagnostic. */
    int64_t SpareFrontMisses() const { return spareMisses_.load(std::memory_order_relaxed); }
    /** Tests: the current song's front is never one the clearing thread owns. */
    bool ActiveFrontClean() const { return FrontClean(active_); }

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
    std::atomic<bool> stop_{false};
    std::atomic<int> deliveredBits_{0};
    LatestValue<DspParams> pending_;
    struct NextMsg { DspParams params; unsigned gen; };
    LatestValue<NextMsg> pendingNext_;
    std::atomic<unsigned> cancelGen_{0};
    unsigned seenCancelGen_ = 0;  // callback-owned
    LatestValue<Overlay> overlay_;
    std::atomic<bool> publishedUnity_{false}, publishedCountIn_{false}, publishedClick_{false};
    SpectrumTap spectrum_;
    void ApplyPending();
    void ApplyConfig(const DspParams& params, bool snap);
    void ApplyOverlay(int channelIso, bool metroOn, float bpm, int num, int den, int64_t offsetMs, float gain, int countInBeats);
    void SetIsoTargets(int iso, int samples);
    void ApplyNext(const DspParams& p);
    void PublishUnity();
    bool CalculateUnity() const;
    bool RampsSettled() const;
    int RampSamples() const;
    void RetargetEq(bool snap);
    float EqPreTarget() const;
    void StartEqSwap();
    void RetireOldEq();
    void RebuildLimiterDelay();
    void ClearLimiter();
    void ProcessPostStretch(float* io, int frames, int channels);
    void MixMetronome(float* io, int frames, int channels, int64_t sourceStartMs, bool countIn);
    void ProcessLimiter(float* io, int frames, int channels);
    void ProcessDither(float* io, int frames, int channels, int bits, float ceiling);
    static float DbToLin(float db);

    DspParams params_{};
    bool targetUnity_ = true;
    int appliedBits_ = 0;  // delivered integer bits the unity decision last saw

    // Front ends: [active_] is the current song, [next_] front B, [spare_] the
    // third (dirty until the clearing thread returns it). Roles are callback-owned;
    // a dirty front is owned by the clearing thread until frontDirty_ drops.
    static constexpr int kFronts = 3;
    SongFrontEnd fronts_[kFronts];
    std::atomic<bool> frontDirty_[kFronts]{};
    int active_ = 0;
    int next_ = 1;
    int spare_ = 2;
    bool nextApplyPending_ = false;  // ConfigureNext arrived while front B was dirty
    std::atomic<int64_t> spareMisses_{0};
    bool FrontClean(int i) const { return !frontDirty_[i].load(std::memory_order_acquire); }
    void ReleaseFront(int i) { frontDirty_[i].store(true, std::memory_order_release); }
    void AdoptPendingNext();
    DspParams nextParams_{};
    bool nextConfigured_ = false;
    bool nextLive_ = false;  // front B rendered since the last promotion

    // EQ: one ramped stereo section per band slot (slot i = host band i), in two
    // preallocated chains. [eqCur_] is the live chain; during an R12-15 swap the
    // other one still runs the old state and the two are crossfaded.
    RampedStereoBiquad eq_[2][DspParams::kMaxEqBands];
    LinearRamp eqPre_[2];
    int eqCur_ = 0;
    int eqFadePos_ = 0;
    int eqFadeLen_ = 0;          // > 0 while a swap crossfade runs
    bool eqSwapPending_ = false; // a swap that arrived mid-fade; starts when it ends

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

    // TPDF dither (callback-owned); reseeded from pendingDitherSeed_ at a buffer boundary.
    TpdfDither dither_;
    std::atomic<uint32_t> pendingDitherSeed_{0};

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
/** Host thread: per-track parameters of the prepared next song (see DspBus::ConfigureNext). */
void DspConfigureNext(const DspParams& params);

}  // namespace trackforge
