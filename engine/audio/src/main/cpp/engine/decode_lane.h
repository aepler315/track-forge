#pragma once

#include "spsc_ring.h"

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace trackforge {

/**
 * Single-lane demux → decode → planar float → SPSC ring (§8.1 / §8.3).
 *
 * Opened from a seekable file descriptor (dup'd from SAF). Decode runs on a
 * dedicated worker; the Oboe callback only pops the ring (never blocks).
 *
 * Decode backends (first that accepts the file wins):
 *  1. FFmpeg (when TF_HAVE_FFMPEG + libffmpeg.so present) — full §8.2 matrix
 *  2. Built-in WAV PCM path — interim so Oboe can play real audio before the
 *     LGPL FFmpeg prebuilts are vendored (build note; removed once FFmpeg lands)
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

    void Start();
    void Stop();
    void Seek(int64_t position_ms);
    void Release();

    /** Consumer: pull up to [frames] of interleaved float stereo into [out]. */
    size_t PullInterleaved(float* out, int frames, int channels);

    int SampleRate() const { return sample_rate_.load(std::memory_order_acquire); }
    int Channels() const { return channels_.load(std::memory_order_acquire); }
    bool IsOpen() const { return open_.load(std::memory_order_acquire); }
    bool DecodeFailed() const { return decode_failed_.load(std::memory_order_acquire); }
    bool Eos() const { return eos_.load(std::memory_order_acquire); }

    /** Source-time position after the last sample the consumer has pulled. */
    int64_t PositionMs() const;

    /** Duration in ms (tag value, or file-derived for WAV when tags were empty). */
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

    /** Opaque FFmpeg handles — defined only when TF_HAVE_FFMPEG (avoids header deps). */
    struct FfmpegState;

    void WorkerMain();
    bool OpenWav(int fd);
    bool OpenFfmpeg(int fd);
    void DecodeWavChunk();
    void DecodeFfmpegChunk();
    void SeekWav(int64_t position_ms);
    void SeekFfmpeg(int64_t position_ms);
    void CloseBackend();
    void CloseFfmpeg();
    bool PushInterleavedToRing(const float* samples, size_t sample_count);

    // Target engine layout after simple channel expand/mix (no soxr yet).
    static constexpr int kEngineChannels = 2;
    // ≥500 ms at 48 kHz stereo float (§8.3) ≈ 48000*0.5*2 = 48000 samples; use 64k.
    static constexpr size_t kRingSamples = 1u << 16;

    std::mutex open_mutex_;
    std::unique_ptr<SpscRing> ring_;
    std::thread worker_;
    std::atomic<bool> worker_run_{false};
    std::atomic<bool> open_{false};
    std::atomic<bool> decode_failed_{false};
    std::atomic<bool> eos_{false};
    std::atomic<bool> seek_pending_{false};
    std::atomic<int64_t> seek_ms_{0};
    std::atomic<int> sample_rate_{48000};
    std::atomic<int> channels_{kEngineChannels};
    std::atomic<int64_t> consumed_frames_{0};
    std::atomic<int64_t> duration_ms_{0};

    Backend backend_ = Backend::None;
    int fd_ = -1;
    std::string uri_;
    WavState wav_;
    std::unique_ptr<FfmpegState> ffmpeg_;

    // Decode scratch (worker only).
    std::vector<float> decode_scratch_;
};

}  // namespace trackforge
