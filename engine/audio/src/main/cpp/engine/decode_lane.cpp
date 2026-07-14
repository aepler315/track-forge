#include "decode_lane.h"

#include <android/log.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <unistd.h>
#include <vector>

#define TF_LOG_TAG "TrackForgeDecode"
#define TF_LOGI(...) __android_log_print(ANDROID_LOG_INFO, TF_LOG_TAG, __VA_ARGS__)
#define TF_LOGW(...) __android_log_print(ANDROID_LOG_WARN, TF_LOG_TAG, __VA_ARGS__)
#define TF_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TF_LOG_TAG, __VA_ARGS__)

#if defined(TF_HAVE_FFMPEG)
// Placeholders — full demux/decode lands when third_party/ffmpeg prebuilts are present.
extern "C" {
// Intentionally empty until libav* headers are on the include path.
}
#endif

namespace trackforge {
namespace {

bool ReadFully(int fd, void* buf, size_t n) {
    auto* p = static_cast<uint8_t*>(buf);
    size_t got = 0;
    while (got < n) {
        const ssize_t r = ::read(fd, p + got, n - got);
        if (r <= 0) return false;
        got += static_cast<size_t>(r);
    }
    return true;
}

uint32_t RdU32LE(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

uint16_t RdU16LE(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
}

}  // namespace

DecodeLane::DecodeLane() {
    ring_ = std::make_unique<SpscRing>(kRingSamples);
    decode_scratch_.resize(4096 * kEngineChannels);
}

DecodeLane::~DecodeLane() {
    Release();
}

bool DecodeLane::Open(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    Release();
    std::lock_guard<std::mutex> lock(open_mutex_);
    fd_ = fd;
    uri_ = uri ? uri : "";
    duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
    decode_failed_.store(false, std::memory_order_release);
    eos_.store(false, std::memory_order_release);
    consumed_frames_.store(0, std::memory_order_release);
    ring_->clear();

    bool ok = false;
#if defined(TF_HAVE_FFMPEG)
    ok = OpenFfmpeg(fd_);
    if (ok) {
        backend_ = Backend::Ffmpeg;
        TF_LOGI("Opened via FFmpeg: %s", uri_.c_str());
    }
#endif
    if (!ok) {
        ok = OpenWav(fd_);
        if (ok) {
            backend_ = Backend::Wav;
            TF_LOGI("Opened via WAV interim decoder rate=%d ch=%d: %s",
                    wav_.file_rate, wav_.file_channels, uri_.c_str());
        }
    }

    if (!ok) {
        TF_LOGW("No decoder accepted fd for %s — lane will emit silence", uri_.c_str());
        decode_failed_.store(true, std::memory_order_release);
        backend_ = Backend::None;
        // Keep fd so Release can close it; silence path still advances by duration.
        open_.store(true, std::memory_order_release);
        sample_rate_.store(48000, std::memory_order_release);
        channels_.store(kEngineChannels, std::memory_order_release);
        if (start_position_ms > 0) {
            const int64_t rate = sample_rate_.load(std::memory_order_relaxed);
            consumed_frames_.store((start_position_ms * rate) / 1000, std::memory_order_release);
        }
        return false;
    }

    open_.store(true, std::memory_order_release);
    if (start_position_ms > 0) {
        if (backend_ == Backend::Wav) {
            SeekWav(start_position_ms);
        }
#if defined(TF_HAVE_FFMPEG)
        else if (backend_ == Backend::Ffmpeg) {
            SeekFfmpeg(start_position_ms);
        }
#endif
        const int64_t rate = sample_rate_.load(std::memory_order_relaxed);
        consumed_frames_.store((start_position_ms * rate) / 1000, std::memory_order_release);
    }
    return true;
}

void DecodeLane::Start() {
    if (worker_run_.load(std::memory_order_acquire)) return;
    if (!open_.load(std::memory_order_acquire)) return;
    if (backend_ == Backend::None) return;  // silence path — nothing to decode
    worker_run_.store(true, std::memory_order_release);
    worker_ = std::thread([this] { WorkerMain(); });
}

void DecodeLane::Stop() {
    worker_run_.store(false, std::memory_order_release);
    if (worker_.joinable()) {
        worker_.join();
    }
}

void DecodeLane::Seek(int64_t position_ms) {
    seek_ms_.store(position_ms < 0 ? 0 : position_ms, std::memory_order_release);
    seek_pending_.store(true, std::memory_order_release);
    // Apply immediately if worker is stopped so position is correct before next Start.
    if (!worker_run_.load(std::memory_order_acquire)) {
        std::lock_guard<std::mutex> lock(open_mutex_);
        if (seek_pending_.exchange(false, std::memory_order_acq_rel)) {
            const int64_t ms = seek_ms_.load(std::memory_order_acquire);
            ring_->clear();
            eos_.store(false, std::memory_order_release);
            if (backend_ == Backend::Wav) SeekWav(ms);
#if defined(TF_HAVE_FFMPEG)
            else if (backend_ == Backend::Ffmpeg) SeekFfmpeg(ms);
#endif
            const int64_t rate = sample_rate_.load(std::memory_order_relaxed);
            consumed_frames_.store((ms * rate) / 1000, std::memory_order_release);
        }
    }
}

void DecodeLane::Release() {
    Stop();
    std::lock_guard<std::mutex> lock(open_mutex_);
    CloseBackend();
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
    backend_ = Backend::None;
    open_.store(false, std::memory_order_release);
    eos_.store(false, std::memory_order_release);
    decode_failed_.store(false, std::memory_order_release);
    consumed_frames_.store(0, std::memory_order_release);
    duration_ms_.store(0, std::memory_order_release);
    uri_.clear();
    if (ring_) ring_->clear();
}

size_t DecodeLane::PullInterleaved(float* out, int frames, int channels) {
    if (frames <= 0 || channels <= 0) return 0;
    const size_t want = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    const size_t got = ring_->pop(out, want);
    if (got < want) {
        std::memset(out + got, 0, (want - got) * sizeof(float));
    }
    // Position advances by frames requested (callback timebase) when playing;
    // engine owns play state and decides whether to call us.
    const int eng_ch = channels_.load(std::memory_order_relaxed);
    if (eng_ch > 0 && got > 0) {
        const int64_t frame_delta = static_cast<int64_t>(got / static_cast<size_t>(eng_ch));
        consumed_frames_.fetch_add(frame_delta, std::memory_order_relaxed);
    } else if (got == 0 && backend_ == Backend::None) {
        // Silence lane: still advance so duration-based end works without audio.
        consumed_frames_.fetch_add(frames, std::memory_order_relaxed);
    } else if (got == 0 && eos_.load(std::memory_order_acquire)) {
        // At EOS with drained ring: advance remaining so Ended can latch.
        consumed_frames_.fetch_add(frames, std::memory_order_relaxed);
    }
    return got / static_cast<size_t>(channels > 0 ? channels : 1);
}

int64_t DecodeLane::PositionMs() const {
    const int rate = sample_rate_.load(std::memory_order_acquire);
    if (rate <= 0) return 0;
    return (consumed_frames_.load(std::memory_order_acquire) * 1000) / rate;
}

void DecodeLane::WorkerMain() {
    while (worker_run_.load(std::memory_order_acquire)) {
        if (seek_pending_.load(std::memory_order_acquire)) {
            std::lock_guard<std::mutex> lock(open_mutex_);
            if (seek_pending_.exchange(false, std::memory_order_acq_rel)) {
                const int64_t ms = seek_ms_.load(std::memory_order_acquire);
                ring_->clear();
                eos_.store(false, std::memory_order_release);
                if (backend_ == Backend::Wav) SeekWav(ms);
#if defined(TF_HAVE_FFMPEG)
                else if (backend_ == Backend::Ffmpeg) SeekFfmpeg(ms);
#endif
                const int64_t rate = sample_rate_.load(std::memory_order_relaxed);
                consumed_frames_.store((ms * rate) / 1000, std::memory_order_release);
            }
        }

        if (eos_.load(std::memory_order_acquire)) {
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
            continue;
        }

        // Keep ≥ ~200 ms in the ring; stop filling when nearly full.
        const size_t avail = ring_->available_write();
        const int rate = sample_rate_.load(std::memory_order_relaxed);
        const size_t low_water = static_cast<size_t>(rate) * kEngineChannels / 5;  // 200 ms
        if (avail < low_water) {
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
            continue;
        }

        {
            std::lock_guard<std::mutex> lock(open_mutex_);
            if (backend_ == Backend::Wav) {
                DecodeWavChunk();
            }
#if defined(TF_HAVE_FFMPEG)
            else if (backend_ == Backend::Ffmpeg) {
                DecodeFfmpegChunk();
            }
#endif
        }
    }
}

bool DecodeLane::OpenWav(int fd) {
    if (fd < 0) return false;
    if (lseek(fd, 0, SEEK_SET) < 0) return false;

    uint8_t hdr[12];
    if (!ReadFully(fd, hdr, 12)) return false;
    if (std::memcmp(hdr, "RIFF", 4) != 0 || std::memcmp(hdr + 8, "WAVE", 4) != 0) {
        return false;
    }

    int audio_format = 0;
    int channels = 0;
    int sample_rate = 0;
    int bits = 0;
    int data_offset = -1;
    int data_size = 0;

    // Walk chunks until data.
    for (;;) {
        uint8_t ch[8];
        if (!ReadFully(fd, ch, 8)) return false;
        const uint32_t size = RdU32LE(ch + 4);
        const off_t chunk_data = lseek(fd, 0, SEEK_CUR);
        if (chunk_data < 0) return false;

        if (std::memcmp(ch, "fmt ", 4) == 0) {
            std::vector<uint8_t> fmt(size);
            if (!ReadFully(fd, fmt.data(), size)) return false;
            if (size < 16) return false;
            audio_format = RdU16LE(fmt.data());
            channels = RdU16LE(fmt.data() + 2);
            sample_rate = static_cast<int>(RdU32LE(fmt.data() + 4));
            bits = RdU16LE(fmt.data() + 14);
        } else if (std::memcmp(ch, "data", 4) == 0) {
            data_offset = static_cast<int>(chunk_data);
            data_size = static_cast<int>(size);
            break;
        } else {
            // Skip unknown chunk (pad to even).
            const off_t skip = static_cast<off_t>(size) + (size & 1);
            if (lseek(fd, skip, SEEK_CUR) < 0) return false;
        }
    }

    if (data_offset < 0 || channels < 1 || sample_rate < 1) return false;
    // PCM integer or IEEE float only for the interim path.
    const bool ieee = (audio_format == 3);
    const bool pcm = (audio_format == 1);
    if (!pcm && !ieee) return false;
    if (pcm && bits != 16 && bits != 24 && bits != 32) return false;
    if (ieee && bits != 32) return false;

    wav_.data_offset = data_offset;
    wav_.data_size = data_size;
    wav_.bits_per_sample = bits;
    wav_.ieee_float = ieee;
    wav_.file_channels = channels;
    wav_.file_rate = sample_rate;
    wav_.bytes_per_frame = channels * (bits / 8);
    if (wav_.bytes_per_frame <= 0) return false;
    wav_.frame_count = data_size / wav_.bytes_per_frame;
    wav_.frame_pos = 0;

    sample_rate_.store(sample_rate, std::memory_order_release);
    channels_.store(kEngineChannels, std::memory_order_release);

    // Prefer file-derived duration when tags didn't provide one.
    if (duration_ms_.load(std::memory_order_relaxed) <= 0 && sample_rate > 0) {
        duration_ms_.store((wav_.frame_count * 1000) / sample_rate, std::memory_order_release);
    }

    if (lseek(fd, data_offset, SEEK_SET) < 0) return false;
    return true;
}

void DecodeLane::SeekWav(int64_t position_ms) {
    if (wav_.file_rate <= 0 || wav_.bytes_per_frame <= 0) return;
    int64_t frame = (position_ms * wav_.file_rate) / 1000;
    if (frame < 0) frame = 0;
    if (frame > wav_.frame_count) frame = wav_.frame_count;
    wav_.frame_pos = frame;
    const off_t off = static_cast<off_t>(wav_.data_offset) +
                      static_cast<off_t>(frame) * wav_.bytes_per_frame;
    if (fd_ >= 0) {
        lseek(fd_, off, SEEK_SET);
    }
    eos_.store(frame >= wav_.frame_count, std::memory_order_release);
}

void DecodeLane::DecodeWavChunk() {
    if (fd_ < 0 || wav_.frame_pos >= wav_.frame_count) {
        eos_.store(true, std::memory_order_release);
        return;
    }

    const size_t max_frames = 1024;
    const int64_t remaining = wav_.frame_count - wav_.frame_pos;
    const size_t frames = static_cast<size_t>(
        remaining < static_cast<int64_t>(max_frames) ? remaining : static_cast<int64_t>(max_frames));
    const size_t bytes = frames * static_cast<size_t>(wav_.bytes_per_frame);
    std::vector<uint8_t> raw(bytes);
    if (!ReadFully(fd_, raw.data(), bytes)) {
        eos_.store(true, std::memory_order_release);
        decode_failed_.store(true, std::memory_order_release);
        return;
    }

    // Convert to interleaved engine stereo float.
    if (decode_scratch_.size() < frames * kEngineChannels) {
        decode_scratch_.resize(frames * kEngineChannels);
    }
    float* out = decode_scratch_.data();
    const int fch = wav_.file_channels;

    for (size_t i = 0; i < frames; ++i) {
        float L = 0.f, R = 0.f;
        const uint8_t* sp = raw.data() + i * static_cast<size_t>(wav_.bytes_per_frame);

        auto sample_at = [&](int ch) -> float {
            if (ch >= fch) ch = 0;
            const uint8_t* p = sp + ch * (wav_.bits_per_sample / 8);
            if (wav_.ieee_float) {
                float v;
                std::memcpy(&v, p, sizeof(float));
                return v;
            }
            if (wav_.bits_per_sample == 16) {
                const int16_t s = static_cast<int16_t>(p[0] | (p[1] << 8));
                return static_cast<float>(s) / 32768.f;
            }
            if (wav_.bits_per_sample == 24) {
                int32_t s = p[0] | (p[1] << 8) | (p[2] << 16);
                if (s & 0x800000) s |= static_cast<int32_t>(0xFF000000);
                return static_cast<float>(s) / 8388608.f;
            }
            // 32-bit PCM
            const int32_t s = static_cast<int32_t>(
                p[0] | (p[1] << 8) | (p[2] << 16) | (p[3] << 24));
            return static_cast<float>(s) / 2147483648.f;
        };

        if (fch == 1) {
            L = R = sample_at(0);
        } else {
            L = sample_at(0);
            R = sample_at(1);
        }
        out[i * 2] = L;
        out[i * 2 + 1] = R;
    }

    size_t written = 0;
    const size_t total = frames * kEngineChannels;
    while (written < total && worker_run_.load(std::memory_order_acquire)) {
        written += ring_->push(out + written, total - written);
        if (written < total) {
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }
    wav_.frame_pos += static_cast<int64_t>(frames);
    if (wav_.frame_pos >= wav_.frame_count) {
        eos_.store(true, std::memory_order_release);
    }
}

bool DecodeLane::OpenFfmpeg(int /*fd*/) {
#if defined(TF_HAVE_FFMPEG)
    // Full demux/decode (AVIOContext on fd) lands with vendored libav*.
    return false;
#else
    return false;
#endif
}

void DecodeLane::SeekFfmpeg(int64_t /*position_ms*/) {
#if defined(TF_HAVE_FFMPEG)
    // av_seek_frame once FFmpeg backend is live.
#endif
}

void DecodeLane::DecodeFfmpegChunk() {
#if defined(TF_HAVE_FFMPEG)
    // av_read_frame → swr → float planar → interleave → ring.
#endif
}

void DecodeLane::CloseBackend() {
    // WAV has no extra handles beyond fd_.
    wav_ = WavState{};
}

}  // namespace trackforge
