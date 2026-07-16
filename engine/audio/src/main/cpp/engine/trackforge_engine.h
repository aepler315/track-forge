#pragma once

#include "dsp_bus.h"

#include <cstdint>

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
    void PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms);

    /**
     * Pre-open the next track without disturbing the current lane.
     * Takes ownership of [fd]. Replaces any previously prepared next.
     */
    void PrepareNextFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms = 0);

    /**
     * Arm a transition into the pre-opened next lane.
     * @param crossfade_ms 0 = gapless cut at primary EOS; >0 = start equal-power fade now.
     */
    void BeginTransition(int64_t crossfade_ms);

    /** Drop a pre-opened next lane (e.g. queue edited). */
    void CancelNext();

    void Play();
    void Pause();
    void Seek(int64_t position_ms);
    void Release();

    int64_t PositionMs() const;
    int64_t DurationMs() const;
    bool IsPlaying() const;
    bool Ended() const;
    const char* PreparedUri() const;

    bool HasNextPrepared() const;
    const char* NextUri() const;
    /** True after a next lane was promoted to primary (gapless or post-crossfade). */
    bool TransitionComplete() const;
    /** Clear the transition-complete latch after the host adopts the new queue item. */
    void ClearTransitionComplete();

    bool EnsureStream();
    void CloseStream();

    /**
     * Route-change rebuild (§8.6): close/reopen Oboe, keep decode lanes, re-seek.
     * [sample_rate_override_hz] ≤0 keeps match-source / current desired rate.
     */
    void RebuildStream(int sample_rate_override_hz, bool resume_playing, int64_t resume_position_ms);

private:
    Engine() = default;
    ~Engine();

    class Impl;
    Impl* impl_ = nullptr;
    Impl& impl();
};

}  // namespace trackforge
