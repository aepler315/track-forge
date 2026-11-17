#pragma once

#include "lane_resampler.h"
#include "spsc_ring.h"
#include "realtime_handoff.h"

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace trackforge {

/**
 * Single-lane demux → decode → float → soxr (engine rate) → SPSC ring (§8.1 / §8.3).
 *
 * Opened from a seekable file descriptor (dup'd from SAF). Decode runs on a
 * dedicated worker; the Oboe callback only pops the ring (never blocks).
 *
 * Decode backends (first that accepts the file wins):
 *  1. FFmpeg (when TF_HAVE_FFMPEG + libffmpeg.so present) — full §8.2 matrix
 *  2. Built-in WAV PCM path — fallback
 *
 * Sample rates:
 *  - SourceSampleRate() = file rate (match-source policy for Oboe)
 *  - SampleRate() = engine/stream rate after soxr (ring timebase)
 *  - SetOutputRate() when Oboe opens at a different rate than the source
 */
class DecodeLane {
public:
    DecodeLane();
    ~DecodeLane();

    DecodeLane(const DecodeLane&) = delete;
    DecodeLane& operator=(const DecodeLane&) = delete;

    /**
     * Open [fd] (ownership transferred; closed on Release). [uri] is diagnostic.
     * Returns false if no backend can open the file — lane stays silent.
     */
    bool Open(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms);

    /**
     * Target rate for the ring / Oboe stream (§8.6). Call after the stream opens
     * with the actual device rate. No-op if equal to current engine rate.
     */
    void SetOutputRate(int engine_rate_hz);

    /** Resampler quality (§8.6 / §19.4). Applied on next Configure. */
    void SetResamplerQuality(LaneResampler::Quality quality);

    void Start();
    void Stop();
    void Seek(int64_t position_ms);
    /**
     * Sample-accurate seek in source frames (§8.4 R8.4-05). The worker seeks at or
     * before the target minus codec pre-roll, decodes, and discards by pts so the
     * first emitted sample is exactly [source_frame].
     */
    void SeekFrame(int64_t source_frame);
    /**
     * Optional window end in source frames (cue end / play-window end, §8.2 / §8.7).
     * The decoder emits nothing at or past it and reports EOS there, so a gapless
     * promotion joins exactly at that sample. −1 clears. Set before Start().
     */
    void SetEndFrame(int64_t source_frame);
    void SetEndMs(int64_t end_ms);
    int64_t EndFrame() const { return end_frame_.load(std::memory_order_acquire); }
    /**
     * Drop buffered PCM and decode again from the current (not yet consumed)
     * source frame, e.g. after the end moved earlier than what was already decoded.
     */
    void Redecode() { SeekFrame(CurrentSourceFrame()); }
    void Release();

    /** Consumer: pull up to [frames] of interleaved float stereo into [out] (engine rate). */
    size_t PullInterleaved(float* out, int frames, int channels);

    /** Engine / ring sample rate (after soxr). */
    int SampleRate() const { return sample_rate_.load(std::memory_order_acquire); }

    /** Native file sample rate (before soxr). */
    int SourceSampleRate() const { return source_rate_.load(std::memory_order_acquire); }

    int Channels() const { return channels_.load(std::memory_order_acquire); }
    /** DSD source decoded to PCM in the worker (§8.2); SourceSampleRate() is the PCM rate. */
    bool IsDsd() const { return dsd_.load(std::memory_order_acquire); }
    bool IsOpen() const { return open_.load(std::memory_order_acquire); }
    bool DecodeFailed() const { return decode_failed_.load(std::memory_order_acquire); }
    bool Drained() const { return Eos() && !SeekPending() && ring_->available_read() == 0; }
    bool Ready(int frames) const { return !test_stalled_.load(std::memory_order_acquire) && !SeekPending() && (eos_.load(std::memory_order_acquire) || ring_->available_read() >= static_cast<size_t>(frames) * kEngineChannels); }
    bool SeekPending() const { return seek_generation_.load(std::memory_order_acquire) != seek_ack_.load(std::memory_order_acquire); }
    bool Eos() const { return eos_.load(std::memory_order_acquire); }
    /**
     * True once the consumer has pulled decoded PCM from this lane since it was
     * opened (a seek or pause does not clear it). A lane that has never sounded may
     * be re-decoded under a new window end without anything audible changing.
     */
    bool HasSounded() const { return sounded_.load(std::memory_order_acquire); }
    /** Host tests: report not-ready (a decode that fell behind) while set. */
    void SetStalledForTest(bool stalled) { test_stalled_.store(stalled, std::memory_order_release); }

    /**
     * Source-time position (ms). At 1.0× tempo this equals engine-time when rates
     * are correctly matched via soxr (§8.5 / §8.6).
     */
    int64_t PositionMs() const;

    /**
     * §8.3 ring sizing: capacity = nextPow2(rate × 2 ch × 0.75 s), so at least
     * 500 ms stays buffered with the 25 % refill threshold at every engine rate.
     */
    static size_t RingSamplesFor(int rate);

    /** Decoded engine-rate frames currently buffered in the ring. */
    size_t BufferedFrames() const { return ring_->available_read() / kEngineChannels; }
    size_t RingCapacityFrames() const { return ring_->capacity() / kEngineChannels; }

    /** Duration in ms (tag value, or file-derived when tags were empty). */
    int64_t DurationMs() const {
        return duration_ms_.load(std::memory_order_acquire);
    }

private:
    enum class Backend { None, Wav, Ffmpeg };

    struct WavState {
        int data_offset = 0;
        int data_size = 0;
        int bytes_per_frame = 0;
        int bits_per_sample = 16;
        bool ieee_float = false;
        int file_channels = 2;
        int file_rate = 44100;
        int64_t frame_pos = 0;   // next frame to decode (source)
        int64_t frame_count = 0;
    };

    /** Opaque FFmpeg handles — defined in cpp under TF_HAVE_FFMPEG. */
    struct FfmpegState;

    void WorkerMain();
    bool OpenWav(int fd);
    bool OpenFfmpeg(int fd);
    void DecodeWavChunk();
    void DecodeFfmpegChunk();
    void SeekWav(int64_t source_frame);
    void SeekFfmpeg(int64_t source_frame);
    int64_t MsToSourceFrames(int64_t ms) const;
    /** Source frame at the current consume position (engine-rate frames scaled back). */
    int64_t CurrentSourceFrame() const;
    void CloseBackend();
    void CloseFfmpeg();
    void ConfigureResamplerUnlocked();
    void FlushResamplerToRing();
    /** Push source-rate interleaved float through soxr into the ring. */
    bool PushSourceInterleaved(const float* samples, size_t sample_count);
    bool PushEngineInterleavedToRing(const float* samples, size_t sample_count);

    static constexpr int kEngineChannels = 2;
    // Default ring before a rate is known (48 kHz worth, see RingSamplesFor).
    static constexpr size_t kRingSamples = 1u << 17;
    /** Reallocate the ring for [rate] when its capacity differs. Producer and consumer excluded. */
    void ResizeRingForRateUnlocked(int rate);

    std::mutex open_mutex_;
    std::unique_ptr<SpscRing> ring_;
    LaneResampler resampler_;
    LaneResampler::Quality resampler_quality_{LaneResampler::Quality::Balanced};
    std::thread worker_;
    std::atomic<bool> worker_run_{false};
    std::atomic<bool> open_{false};
    std::atomic<bool> decode_failed_{false};
    std::atomic<bool> eos_{false};
    std::atomic<bool> sounded_{false};
    std::atomic<bool> test_stalled_{false};
    RealtimeGate consume_gate_;
    std::atomic<uint64_t> seek_generation_{0}, seek_ack_{0};
    std::atomic<int64_t> seek_ms_{0};
    std::atomic<int64_t> seek_frame_{0};    // source frames
    std::atomic<int64_t> end_frame_{-1};    // source frames, −1 = none
    std::atomic<bool> dsd_{false};
    std::atomic<int> sample_rate_{48000};   // engine / ring rate
    std::atomic<int> source_rate_{48000};   // file rate
    std::atomic<int> channels_{kEngineChannels};
    std::atomic<int64_t> consumed_frames_{0};  // engine-rate frames pulled
    std::atomic<int64_t> duration_ms_{0};

    Backend backend_ = Backend::None;
    int fd_ = -1;
    std::string uri_;
    WavState wav_;
    std::unique_ptr<FfmpegState> ffmpeg_;

    // Decode + resample scratch (worker only).
    std::vector<float> decode_scratch_;
    std::vector<float> resample_scratch_;
};

}  // namespace trackforge
