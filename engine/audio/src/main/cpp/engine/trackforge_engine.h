#pragma once

#include "dsp_bus.h"
#include "output_policy.h"
#include "transport_events.h"

#include <cstdint>
#include <string>

// Public engine API — prefab-published header root (§B.1).
// Transport + dual decode lanes (gapless / equal-power crossfade) + DSP bus.

namespace trackforge {

/** Version string of the native engine, e.g. "0.1.0-m1". */
const char* EngineVersion();

void DspProcessUnity(const float* in, float* out, int frames, int channels);
void DspProcessBus(const float* in, float* out, int frames, int channels);
void DspProcessBus(const float* in, int inFrames, float* out, int outFrames, int channels);
int DspSourceFramesFor(int outFrames);
void DspConfigure(const DspParams& params);
void DspSetSampleRate(int sampleRate);
bool DspIsUnity();
void DspSetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                           int64_t offsetMs, float gain, int countInBeats);
void DspSetSourceTimeMs(int64_t sourceMs);
bool DspCountInActive();
void DspConfigureNext(const DspParams& params);

/**
 * Singleton native transport. Threading model (§8.3):
 *  - prepare/play/pause/seek/release/prepareNext/beginTransition: JVM threads
 *  - decode workers fill SPSC rings off the real-time path
 *  - Oboe callback: never blocks; pull lane(s) → optional equal-power mix → DSP → out
 *
 * Gapless / crossfade (§9):
 *  - PrepareNextFd pre-opens the following track on a second lane
 *  - BeginTransition(crossfadeMs): 0 = hard cut at current EOS (gapless);
 *    >0 = equal-power crossfade over that many milliseconds starting now
 */
class Engine {
public:
    static Engine& Instance();

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms);
    bool PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms);

    /**
     * Pre-open the next track without disturbing the current lane.
     * Borrows [fd] for this call and duplicates it. Replaces any previously prepared next.
     */
    bool PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms = 0);

    /**
     * Arm a transition into the pre-opened next lane.
     * @param crossfade_ms 0 = gapless cut at primary EOS; >0 = start equal-power fade now.
     */
    void BeginTransition(int64_t crossfade_ms);

    /**
     * Promote the pre-opened next lane immediately (manual skip, 0 ms crossfade),
     * regardless of the primary position. Hard-skip discontinuity (§8.10); raises
     * TransitionComplete. Returns false when no healthy next lane is prepared.
     */
    bool PromoteNextNow();

    /**
     * Sample-accurate end of the current play window (cue end / play-window end) in
     * source-time ms; the lane emits nothing past it and drains there, so the
     * gapless join with the next lane is exact. ≤0 clears. Set right after prepare.
     */
    void SetWindowEndMs(int64_t end_ms);
    /** Same, for the pre-opened next lane(s). */
    void SetNextWindowEndMs(int64_t end_ms);

    /**
     * Host tests only: make the pre-opened next lane(s) report not-ready, as if
     * their decode had fallen behind, to exercise the R8.3-05 hold at a gapless join.
     */
    void StallNextLaneForTest(bool stalled);

    /** Drop a pre-opened next lane (e.g. queue edited). */
    void CancelNext();

    /**
     * §21.3 offline render harness: render [frames] interleaved stereo float frames
     * through the exact callback path (lanes → DSP bus → sink input) without Oboe.
     * Host tests only; never call while a live stream is pulling the callback.
     * Returns frames rendered (0 when a control publication held the gate).
     */
    int RenderOffline(float* out, int frames);

    void Play();
    void Pause();
    void Seek(int64_t position_ms);
    void Release();

    int64_t PositionMs() const;
    int64_t DurationMs() const;
    bool IsPlaying() const;
    bool Ended() const;
    int FailureCode() const;
    bool IsBuffering() const;
    std::string PreparedUri() const;

    bool HasNextPrepared() const;
    std::string NextUri() const;
    /** True after a next lane was promoted to primary (gapless or post-crossfade). */
    bool TransitionComplete() const;
    /** Clear the transition-complete latch after the host adopts the new queue item. */
    void ClearTransitionComplete();

    bool EnsureStream();
    void CloseStream();

    /**
     * §19.4 / §8.6 output configuration: performance mode, bit depth, buffer size,
     * resampler quality and the resolved rate policy (forced rate + the routed
     * sink's supported rates). Stream-shape changes rebuild an open stream with
     * position and play state preserved; resampler quality reaches every lane.
     */
    void ConfigureOutput(const OutputConfig& config);

    /**
     * Negotiated stream parameters for the tech readout (R8.6-10), as six values:
     * sample rate, delivered integer bits (0 = float), framesPerBurst,
     * bufferSizeInFrames, bufferCapacityInFrames, performance mode
     * (0 none, 1 low latency, 2 power saving). All 0 before the first open.
     */
    void GetOutputInfo(int32_t* out) const;

    /** True once after the output route was lost (stream disconnected and rebuilt). */
    bool TakeRouteLost();

    /**
     * Route-change rebuild (§8.6): close/reopen Oboe, keep decode lanes, re-seek.
     * [sample_rate_override_hz] ≤0 keeps match-source / current desired rate.
     */
    void RebuildStream(int sample_rate_override_hz, bool resume_playing, int64_t resume_position_ms);

    /**
     * Open N stem lanes in sample-sync (§8.1 / §8.4). Replaces the primary decode
     * lane. Borrows each fd for this call; owned duplicates are closed on Release. Duration is
     * max(provided, decoded). [logical_uri] is the host identity (e.g. "stems:<id>").
     * Graphs beyond the engine cap are rejected.
     */
    bool PrepareStems(
        const int* fds,
        const char* const* uris,
        const int64_t* durations_ms,
        int count,
        int64_t start_position_ms,
        const char* logical_uri);

    /**
     * Pre-open stem lanes for a variant swap without disturbing the current graph.
     * Borrows each fd; a graph beyond the lane cap is rejected.
     */
    bool PrepareIncomingStems(
        const int* fds,
        const char* const* uris,
        const int64_t* durations_ms,
        int count,
        int64_t start_position_ms,
        const char* logical_uri);

    /**
     * Equal-power swap into the pre-opened next file or incoming stems at the
     * current source-time. Does not raise TransitionComplete (queue stays put).
     * [crossfade_ms] 0 = instant promote.
     */
    void BeginVariantSwap(int64_t crossfade_ms);

    /**
     * §9 queue transition (next song) into the pre-opened incoming stem set.
     * [crossfade_ms] > 0 crossfades now through the dual front end; 0 joins at the
     * end of the current graph. Raises TransitionComplete.
     */
    void BeginStemTransition(int64_t crossfade_ms);

    /** Per-lane linear gains (0 = mute). Missing entries stay at 1; extras ignored. */
    void SetStemGains(const float* linear_gains, int count);

    int StemCount() const;
    int IncomingStemCount() const;

    /**
     * §8.7 A-B loop in source-time milliseconds. Wrap is sample-accurate with a
     * 5 ms internal equal-power crossfade. Pass end_ms <= start_ms to clear.
     */
    void SetLoop(int64_t start_ms, int64_t end_ms);
    void ClearLoop();
    int64_t LoopWrapCount() const;

    /**
     * §8.3b [R8.3b-01]–[R8.3b-03] typed transport events. The render path (Oboe callback or
     * RenderOffline) writes them to a lock-free SPSC ring; control threads to a side queue.
     * One non-realtime transport thread drains them here, in order, each stamped with its
     * presentation time (CLOCK_MONOTONIC ns, §8.3a). Returns how many were written to [out].
     */
    int DrainTransportEvents(TransportEvent* out, int max);
    /** Item token of the current item (assigned at prepare; becomes the next's at a boundary). */
    int64_t CurrentItemToken() const;
    /** Item token of the pre-opened next item, 0 when none. */
    int64_t NextItemToken() const;
    /** Events lost to a full ring or queue (should stay 0). */
    uint64_t DroppedTransportEvents();

private:
    Engine();
    ~Engine();

    class Impl;
    Impl* impl_ = nullptr;
    Impl& impl();
};

}  // namespace trackforge
