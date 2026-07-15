#pragma once

#include "dsp_bus.h"

#include <cstdint>

// Public engine API — this directory is the prefab-published header root (§B.1).
// Single-lane transport + DSP bus + decode lane (FFmpeg/soxr when vendored).

namespace trackforge {

/** Version string of the native engine, e.g. "0.1.0-m1". */
const char* EngineVersion();

/**
 * Process [frames] of interleaved float32 audio through the unity DSP bus
 * (EQ/reverb/stretch bypassed, RG off, dither off). §21.3 null-test path:
 * out == in bit-exactly for IEEE float identity.
 */
void DspProcessUnity(const float* in, float* out, int frames, int channels);

/**
 * Process one buffer through the configured bus
 * (trim → RG → EQ → limiter → dither; stretch/reverb/spatial bypassed until wired).
 * Safe to call from the Oboe callback — no allocation.
 */
void DspProcessBus(const float* in, float* out, int frames, int channels);

/** Host-thread DSP configuration (buffer-boundary apply inside DspBus). */
void DspConfigure(const DspParams& params);
void DspSetSampleRate(int sampleRate);
bool DspIsUnity();

/**
 * Singleton native transport. Threading model (§8.3):
 *  - prepare/play/pause/seek/release: called from the JVM (any thread); posts to atomics
 *  - decode worker fills SPSC ring off the real-time path
 *  - Oboe data callback: never blocks; pops ring → DSP → out
 */
class Engine {
public:
    static Engine& Instance();

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    /** URI-only prepare (silence clock). Prefer PrepareFd for real decode. */
    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms);

    /**
     * Prepare with a seekable file descriptor. Takes ownership of [fd] (closes on Release).
     * Caller should pass a dup'd FD from ParcelFileDescriptor.
     */
    void PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms);

    void Play();
    void Pause();
    void Seek(int64_t position_ms);
    void Release();

    int64_t PositionMs() const;
    int64_t DurationMs() const;
    bool IsPlaying() const;
    bool Ended() const;
    const char* PreparedUri() const;

    /** Open or rebuild the Oboe output stream (called on first Play). */
    bool EnsureStream();

    void CloseStream();

private:
    Engine() = default;
    ~Engine();

    class Impl;
    Impl* impl_ = nullptr;
    Impl& impl();
};

}  // namespace trackforge
