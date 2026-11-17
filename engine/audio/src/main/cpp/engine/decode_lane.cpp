#include "decode_lane.h"
#include "dsd_conditioner.h"

#include <android/log.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

#define TF_LOG_TAG "TrackForgeDecode"
#define TF_LOGI(...) __android_log_print(ANDROID_LOG_INFO, TF_LOG_TAG, __VA_ARGS__)
#define TF_LOGW(...) __android_log_print(ANDROID_LOG_WARN, TF_LOG_TAG, __VA_ARGS__)
#define TF_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TF_LOG_TAG, __VA_ARGS__)

#if defined(TF_HAVE_FFMPEG)
extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/opt.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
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

#if defined(TF_HAVE_FFMPEG)

constexpr int kAvioBufSize = 64 * 1024;

int AvioRead(void* opaque, uint8_t* buf, int buf_size) {
    const int fd = *static_cast<int*>(opaque);
    const ssize_t n = ::read(fd, buf, static_cast<size_t>(buf_size));
    if (n == 0) return AVERROR_EOF;
    if (n < 0) return AVERROR(EIO);
    return static_cast<int>(n);
}

int64_t AvioSeek(void* opaque, int64_t offset, int whence) {
    const int fd = *static_cast<int*>(opaque);
    if (whence == AVSEEK_SIZE) {
        struct stat st {};
        if (::fstat(fd, &st) != 0) return AVERROR(EIO);
        return static_cast<int64_t>(st.st_size);
    }
    int std_whence = SEEK_SET;
    if (whence == SEEK_CUR) std_whence = SEEK_CUR;
    else if (whence == SEEK_END) std_whence = SEEK_END;
    else if (whence == SEEK_SET) std_whence = SEEK_SET;
    else return AVERROR(EINVAL);
    const off_t r = ::lseek(fd, static_cast<off_t>(offset), std_whence);
    if (r < 0) return AVERROR(EIO);
    return static_cast<int64_t>(r);
}

const char* AvErr(int err) {
    static thread_local char buf[AV_ERROR_MAX_STRING_SIZE];
    av_strerror(err, buf, sizeof(buf));
    return buf;
}

#endif  // TF_HAVE_FFMPEG

}  // namespace

#if defined(TF_HAVE_FFMPEG)
struct DecodeLane::FfmpegState {
    AVFormatContext* fmt = nullptr;
    AVCodecContext* codec = nullptr;
    SwrContext* swr = nullptr;
    AVIOContext* avio = nullptr;
    uint8_t* avio_buf = nullptr;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    int stream_index = -1;
    int src_rate = 0;        // reported source rate (PCM target rate for DSD)
    int dec_rate = 0;        // decoder output rate (DSD/8 for DSD)
    int factor = 1;          // dec_rate / src_rate
    int64_t start_pts = 0;   // stream start_time in time_base units
    int64_t next_sample = -1;  // decoder-rate index of the next decoded sample, −1 unknown
    int64_t trim_to = -1;      // decoder-rate seek target still to reach, −1 none
    bool reached_end = false;  // window end frame reached
    bool dsd = false;
    DsdConditioner dsd_cond;
    std::vector<float> dsd_out;
    // Leftover interleaved float from last convert not yet pushed to the ring.
    std::vector<float> pending;
    size_t pending_off = 0;
};
#else
// Complete type for unique_ptr when FFmpeg is not linked.
struct DecodeLane::FfmpegState {};
#endif

size_t DecodeLane::RingSamplesFor(int rate) {
    // Rates above the 192 kHz engine cap only occur before SetOutputRate (source
    // rate); bound them so a DXD file cannot allocate an unbounded ring.
    const int r = rate <= 0 ? 48000 : (rate > 384000 ? 384000 : rate);
    const size_t want = static_cast<size_t>(r) * kEngineChannels * 3u / 4u;
    size_t cap = 1u << 15;
    while (cap < want) cap <<= 1;
    return cap;
}

void DecodeLane::ResizeRingForRateUnlocked(int rate) {
    const size_t want = RingSamplesFor(rate);
    if (ring_ && ring_->capacity() == want) {
        ring_->clear();
        return;
    }
    ring_ = std::make_unique<SpscRing>(want);
}

DecodeLane::DecodeLane() {
    ring_ = std::make_unique<SpscRing>(kRingSamples);
    decode_scratch_.resize(4096 * kEngineChannels);
    resample_scratch_.resize(8192 * kEngineChannels);
}

DecodeLane::~DecodeLane() {
    Release();
}

bool DecodeLane::Open(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    NonRealtimeWork();
    Release();
    std::lock_guard<std::mutex> lock(open_mutex_);
    fd_ = fd;
    uri_ = uri ? uri : "";
    duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
    decode_failed_.store(false, std::memory_order_release);
    eos_.store(false, std::memory_order_release);
    sounded_.store(false, std::memory_order_release);
    consumed_frames_.store(0, std::memory_order_release);
    ring_->clear();
    seek_generation_.store(0); seek_ack_.store(0);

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
        decode_failed_.store(true, std::memory_order_release);
        backend_ = Backend::None;
        open_.store(false, std::memory_order_release);
        if (fd_ >= 0) { ::close(fd_); fd_ = -1; }
        return false;
    }

    ConfigureResamplerUnlocked();
    {
        RealtimeGate::Write reset(consume_gate_);
        ResizeRingForRateUnlocked(sample_rate_.load(std::memory_order_relaxed));
    }
    open_.store(true, std::memory_order_release);
    if (start_position_ms > 0) {
        const int64_t frame = MsToSourceFrames(start_position_ms);
        if (backend_ == Backend::Wav) {
            SeekWav(frame);
        }
#if defined(TF_HAVE_FFMPEG)
        else if (backend_ == Backend::Ffmpeg) {
            SeekFfmpeg(frame);
        }
#endif
        resampler_.Reset();
        const int64_t rate = sample_rate_.load(std::memory_order_relaxed);
        const int64_t src = source_rate_.load(std::memory_order_relaxed);
        consumed_frames_.store(src > 0 ? (frame * rate) / src : 0, std::memory_order_release);
    }
    return true;
}

void DecodeLane::SetOutputRate(int engine_rate_hz) {
    NonRealtimeWork();
    if (engine_rate_hz <= 0) return;
    if (sample_rate_.load(std::memory_order_acquire) == engine_rate_hz) return;
    const bool restart = worker_run_.load(std::memory_order_acquire);
    const int64_t position = CurrentSourceFrame();
    Stop();
    std::unique_lock<std::mutex> lock(open_mutex_);
    RealtimeGate::Write reset(consume_gate_);
    sample_rate_.store(engine_rate_hz, std::memory_order_release);
    ConfigureResamplerUnlocked();
    // Drop any ring audio at the old rate and resize for the new one; worker refills.
    ResizeRingForRateUnlocked(engine_rate_hz);
    resampler_.Reset();
    if (backend_ == Backend::Wav) SeekWav(position);
#if defined(TF_HAVE_FFMPEG)
    else if (backend_ == Backend::Ffmpeg) {
        if (ffmpeg_ && ffmpeg_->dsd) {
            // R8.2-03: passband ≤ 24 kHz at engine rates ≤ 96 kHz, 50 kHz above.
            ffmpeg_->dsd_cond.Configure(ffmpeg_->dec_rate, DsdConditioner::PassbandForEngineRate(engine_rate_hz));
        }
        SeekFfmpeg(position);
    }
#endif
    {
        const int64_t src = source_rate_.load(std::memory_order_relaxed);
        consumed_frames_.store(src > 0 ? position * engine_rate_hz / src : 0, std::memory_order_release);
    }
    lock.unlock();
    if (restart) Start();
}

void DecodeLane::SetResamplerQuality(LaneResampler::Quality quality) {
    std::lock_guard<std::mutex> lock(open_mutex_);
    resampler_quality_ = quality;
    ConfigureResamplerUnlocked();
    resampler_.Reset();
}

void DecodeLane::ConfigureResamplerUnlocked() {
    const int src = source_rate_.load(std::memory_order_relaxed);
    const int eng = sample_rate_.load(std::memory_order_relaxed);
    const int ch = channels_.load(std::memory_order_relaxed);
    if (src <= 0 || eng <= 0) return;
    resampler_.Configure(src, eng, ch > 0 ? ch : kEngineChannels, resampler_quality_);
}

void DecodeLane::Start() {
    NonRealtimeWork();
    if (worker_run_.load(std::memory_order_acquire)) return;
    if (!open_.load(std::memory_order_acquire)) return;
    if (backend_ == Backend::None) return;  // silence path — nothing to decode
    worker_run_.store(true, std::memory_order_release);
    worker_ = std::thread([this] { WorkerMain(); });
}

void DecodeLane::Stop() {
    NonRealtimeWork();
    worker_run_.store(false, std::memory_order_release);
    if (worker_.joinable()) {
        worker_.join();
    }
}

int64_t DecodeLane::MsToSourceFrames(int64_t ms) const {
    const int64_t src = source_rate_.load(std::memory_order_acquire);
    if (ms <= 0 || src <= 0) return 0;
    return (ms * src + 500) / 1000;
}

int64_t DecodeLane::CurrentSourceFrame() const {
    if (SeekPending()) return seek_frame_.load(std::memory_order_acquire);
    const int64_t eng = sample_rate_.load(std::memory_order_acquire);
    const int64_t src = source_rate_.load(std::memory_order_acquire);
    if (eng <= 0 || src <= 0) return 0;
    return consumed_frames_.load(std::memory_order_acquire) * src / eng;
}

void DecodeLane::SetEndFrame(int64_t source_frame) {
    end_frame_.store(source_frame < 0 ? -1 : source_frame, std::memory_order_release);
}

void DecodeLane::SetEndMs(int64_t end_ms) {
    SetEndFrame(end_ms <= 0 ? -1 : MsToSourceFrames(end_ms));
}

void DecodeLane::SeekFrame(int64_t source_frame) {
    const int64_t frame = source_frame < 0 ? 0 : source_frame;
    const int64_t src = source_rate_.load(std::memory_order_acquire);
    seek_frame_.store(frame, std::memory_order_release);
    seek_ms_.store(src > 0 ? frame * 1000 / src : 0, std::memory_order_release);
    seek_generation_.fetch_add(1, std::memory_order_acq_rel);
}

void DecodeLane::Seek(int64_t position_ms) {
    const int64_t ms = position_ms < 0 ? 0 : position_ms;
    seek_frame_.store(MsToSourceFrames(ms), std::memory_order_release);
    seek_ms_.store(ms, std::memory_order_release);
    seek_generation_.fetch_add(1, std::memory_order_acq_rel);
    // Only the decode worker acknowledges seeks. Even loop wraps are a bounded
    // request: no callback decoder I/O and no consumer index reset here.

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
    sounded_.store(false, std::memory_order_release);
    decode_failed_.store(false, std::memory_order_release);
    consumed_frames_.store(0, std::memory_order_release);
    duration_ms_.store(0, std::memory_order_release);
    uri_.clear();
    if (ring_) ring_->clear();
}

size_t DecodeLane::PullInterleaved(float* out, int frames, int channels) {
    if (frames <= 0 || channels <= 0) return 0;
    const size_t want = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    RealtimeGate::Read read(consume_gate_);
    if (!read || SeekPending()) { std::memset(out, 0, want * sizeof(float)); return 0; }
    const size_t got = ring_->pop(out, want);
    if (got > 0 && !sounded_.load(std::memory_order_relaxed)) sounded_.store(true, std::memory_order_release);
    if (got < want) {
        std::memset(out + got, 0, (want - got) * sizeof(float));
    }
    const int eng_ch = channels_.load(std::memory_order_relaxed);
    if (eng_ch > 0 && got > 0) {
        const int64_t frame_delta = eos_.load(std::memory_order_acquire) && got < want ? frames : static_cast<int64_t>(got / static_cast<size_t>(eng_ch));
        consumed_frames_.fetch_add(frame_delta, std::memory_order_relaxed);
    } else if (got == 0 && backend_ == Backend::None) {
        consumed_frames_.fetch_add(frames, std::memory_order_relaxed);
    } else if (got == 0 && eos_.load(std::memory_order_acquire)) {
        consumed_frames_.fetch_add(frames, std::memory_order_relaxed);
    }
    return got / static_cast<size_t>(channels > 0 ? channels : 1);
}

int64_t DecodeLane::PositionMs() const {
    if (SeekPending()) return seek_ms_.load(std::memory_order_acquire);
    const int rate = sample_rate_.load(std::memory_order_acquire);
    if (rate <= 0) return 0;
    return (consumed_frames_.load(std::memory_order_acquire) * 1000) / rate;
}

bool DecodeLane::PushEngineInterleavedToRing(const float* samples, size_t sample_count) {
    size_t written = 0;
    while (written < sample_count && worker_run_.load(std::memory_order_acquire) && !SeekPending()) {
        written += ring_->push(samples + written, sample_count - written);
        if (written < sample_count) {
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }
    return written == sample_count || !worker_run_.load(std::memory_order_acquire);
}

bool DecodeLane::PushSourceInterleaved(const float* samples, size_t sample_count) {
    if (!samples || sample_count == 0) return true;
    const int ch = channels_.load(std::memory_order_relaxed);
    const size_t channels = static_cast<size_t>(ch > 0 ? ch : kEngineChannels);
    size_t in_frames = sample_count / channels;

    if (resampler_.IsPassthrough()) {
        return PushEngineInterleavedToRing(samples, sample_count);
    }

    const int src = source_rate_.load(std::memory_order_relaxed);
    const int eng = sample_rate_.load(std::memory_order_relaxed);
    size_t out_cap = in_frames * channels * 2 + channels * 64;
    if (src > 0 && eng > src) {
        out_cap = (in_frames * static_cast<size_t>(eng) / static_cast<size_t>(src) + 128) * channels;
    }
    if (resample_scratch_.size() < out_cap) {
        resample_scratch_.resize(out_cap);
    }

    size_t in_off = 0;
    while (in_off < in_frames && worker_run_.load(std::memory_order_acquire)) {
        size_t consumed = 0;
        const size_t produced = resampler_.Process(
            samples + in_off * channels,
            in_frames - in_off,
            resample_scratch_.data(),
            resample_scratch_.size(),
            &consumed);
        if (consumed == 0 && produced == 0) break;
        if (produced > 0) {
            if (!PushEngineInterleavedToRing(resample_scratch_.data(), produced)) return false;
        }
        in_off += consumed > 0 ? consumed : (in_frames - in_off);
    }
    return true;
}

void DecodeLane::FlushResamplerToRing() {
    if (resampler_.IsPassthrough()) return;
    if (resample_scratch_.size() < 4096 * kEngineChannels) {
        resample_scratch_.resize(4096 * kEngineChannels);
    }
    for (int i = 0; i < 16; ++i) {
        size_t consumed = 0;
        const size_t produced = resampler_.Process(
            nullptr, 0, resample_scratch_.data(), resample_scratch_.size(), &consumed);
        if (produced == 0) break;
        PushEngineInterleavedToRing(resample_scratch_.data(), produced);
    }
}

void DecodeLane::WorkerMain() {
    NonRealtimeWork();
    while (worker_run_.load(std::memory_order_acquire)) {
        if (SeekPending()) {
            std::lock_guard<std::mutex> lock(open_mutex_);
            const auto generation = seek_generation_.load(std::memory_order_acquire);
            {
                RealtimeGate::Write reset(consume_gate_);
                const int64_t frame = seek_frame_.load(std::memory_order_acquire);
                ring_->clear();
                eos_.store(false, std::memory_order_release);
                if (backend_ == Backend::Wav) SeekWav(frame);
#if defined(TF_HAVE_FFMPEG)
                else if (backend_ == Backend::Ffmpeg) SeekFfmpeg(frame);
#endif
                resampler_.Reset();
                const int64_t rate = sample_rate_.load(std::memory_order_relaxed);
                const int64_t src = source_rate_.load(std::memory_order_relaxed);
                consumed_frames_.store(src > 0 ? (frame * rate) / src : 0, std::memory_order_release);
            }
            seek_ack_.store(generation, std::memory_order_release);
        }

        if (eos_.load(std::memory_order_acquire)) {
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
            continue;
        }

        // Refill once a quarter of the ring is free: the ring then holds ≥ 75 % of
        // its rate-scaled capacity (≥ 560 ms) in steady state (§8.3).
        const size_t avail = ring_->available_write();
        const size_t low_water = ring_->capacity() / 4;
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
            const off_t skip = static_cast<off_t>(size) + (size & 1);
            if (lseek(fd, skip, SEEK_CUR) < 0) return false;
        }
    }

    if (data_offset < 0 || channels < 1 || sample_rate < 1) return false;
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

    source_rate_.store(sample_rate, std::memory_order_release);
    // Default engine rate = source until Oboe reports the actual stream rate.
    sample_rate_.store(sample_rate, std::memory_order_release);
    channels_.store(kEngineChannels, std::memory_order_release);

    if (duration_ms_.load(std::memory_order_relaxed) <= 0 && sample_rate > 0) {
        duration_ms_.store((wav_.frame_count * 1000) / sample_rate, std::memory_order_release);
    }

    if (lseek(fd, data_offset, SEEK_SET) < 0) return false;
    return true;
}

void DecodeLane::SeekWav(int64_t source_frame) {
    if (wav_.file_rate <= 0 || wav_.bytes_per_frame <= 0) return;
    int64_t frame = source_frame;
    if (frame < 0) frame = 0;
    if (frame > wav_.frame_count) frame = wav_.frame_count;
    wav_.frame_pos = frame;
    const off_t off = static_cast<off_t>(wav_.data_offset) +
                      static_cast<off_t>(frame) * wav_.bytes_per_frame;
    if (fd_ >= 0) {
        lseek(fd_, off, SEEK_SET);
    }
    const int64_t end = end_frame_.load(std::memory_order_acquire);
    const int64_t last = end >= 0 && end < wav_.frame_count ? end : wav_.frame_count;
    eos_.store(frame >= last, std::memory_order_release);
}

void DecodeLane::DecodeWavChunk() {
    const int64_t end = end_frame_.load(std::memory_order_acquire);
    const int64_t last = end >= 0 && end < wav_.frame_count ? end : wav_.frame_count;
    if (fd_ < 0 || wav_.frame_pos >= last) {
        FlushResamplerToRing();
        eos_.store(true, std::memory_order_release);
        return;
    }

    const size_t max_frames = 1024;
    const int64_t remaining = last - wav_.frame_pos;
    const size_t frames = static_cast<size_t>(
        remaining < static_cast<int64_t>(max_frames) ? remaining : static_cast<int64_t>(max_frames));
    const size_t bytes = frames * static_cast<size_t>(wav_.bytes_per_frame);
    std::vector<uint8_t> raw(bytes);
    if (!ReadFully(fd_, raw.data(), bytes)) {
        eos_.store(true, std::memory_order_release);
        decode_failed_.store(true, std::memory_order_release);
        return;
    }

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

    PushSourceInterleaved(out, frames * kEngineChannels);
    wav_.frame_pos += static_cast<int64_t>(frames);
    if (wav_.frame_pos >= last) {
        FlushResamplerToRing();
        eos_.store(true, std::memory_order_release);
    }
}

// --- FFmpeg backend (§8.2 full matrix via LGPL libffmpeg.so) -----------------

bool DecodeLane::OpenFfmpeg(int fd) {
#if !defined(TF_HAVE_FFMPEG)
    (void)fd;
    return false;
#else
    if (fd < 0) return false;
    if (lseek(fd, 0, SEEK_SET) < 0) return false;

    auto state = std::make_unique<FfmpegState>();
    state->avio_buf = static_cast<uint8_t*>(av_malloc(kAvioBufSize));
    if (!state->avio_buf) return false;

    state->avio = avio_alloc_context(
        state->avio_buf, kAvioBufSize,
        /*write_flag=*/0,
        /*opaque=*/&fd_,
        AvioRead, nullptr, AvioSeek);
    if (!state->avio) {
        av_free(state->avio_buf);
        state->avio_buf = nullptr;
        return false;
    }
    // avio owns avio_buf after success.
    state->avio_buf = nullptr;

    state->fmt = avformat_alloc_context();
    if (!state->fmt) {
        CloseFfmpeg();
        return false;
    }
    state->fmt->pb = state->avio;
    state->fmt->flags |= AVFMT_FLAG_CUSTOM_IO;

    int err = avformat_open_input(&state->fmt, uri_.empty() ? "fd" : uri_.c_str(),
                                  nullptr, nullptr);
    if (err < 0) {
        TF_LOGW("avformat_open_input: %s", AvErr(err));
        // avformat_open_input frees fmt on failure sometimes; neutralize.
        if (state->fmt) {
            // pb still ours if open failed early
            state->fmt->pb = nullptr;
            avformat_free_context(state->fmt);
            state->fmt = nullptr;
        }
        avio_context_free(&state->avio);
        return false;
    }

    err = avformat_find_stream_info(state->fmt, nullptr);
    if (err < 0) {
        TF_LOGW("avformat_find_stream_info: %s", AvErr(err));
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }

    err = av_find_best_stream(state->fmt, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (err < 0) {
        TF_LOGW("no audio stream: %s", AvErr(err));
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }
    state->stream_index = err;
    AVStream* stream = state->fmt->streams[state->stream_index];
    const AVCodec* decoder = avcodec_find_decoder(stream->codecpar->codec_id);
    if (!decoder) {
        TF_LOGW("no decoder for codec_id=%d", static_cast<int>(stream->codecpar->codec_id));
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }

    state->codec = avcodec_alloc_context3(decoder);
    if (!state->codec) {
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }
    err = avcodec_parameters_to_context(state->codec, stream->codecpar);
    if (err < 0) {
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }
    err = avcodec_open2(state->codec, decoder, nullptr);
    if (err < 0) {
        TF_LOGW("avcodec_open2: %s", AvErr(err));
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }

    state->dec_rate = state->codec->sample_rate > 0 ? state->codec->sample_rate : 48000;
    const AVCodecID codec_id = stream->codecpar->codec_id;
    state->dsd = codec_id == AV_CODEC_ID_DSD_LSBF || codec_id == AV_CODEC_ID_DSD_MSBF ||
                 codec_id == AV_CODEC_ID_DSD_LSBF_PLANAR || codec_id == AV_CODEC_ID_DSD_MSBF_PLANAR;
    // §8.2 R8.2-03: DSD/8 float from FFmpeg → low-pass + decimate to 176.4 kHz PCM.
    state->src_rate = state->dsd ? DsdConditioner::OutputRateFor(state->dec_rate) : state->dec_rate;
    state->factor = state->dec_rate / state->src_rate > 0 ? state->dec_rate / state->src_rate : 1;
    if (state->dsd) {
        state->dsd_cond.Configure(state->dec_rate, DsdConditioner::PassbandForEngineRate(state->src_rate));
        TF_LOGI("DSD source: decoder %d Hz -> PCM %d Hz", state->dec_rate, state->src_rate);
    }
    state->start_pts = stream->start_time != AV_NOPTS_VALUE ? stream->start_time : 0;
    AVChannelLayout out_layout = AV_CHANNEL_LAYOUT_STEREO;
    AVChannelLayout in_layout {};
    if (state->codec->ch_layout.nb_channels > 0) {
        av_channel_layout_copy(&in_layout, &state->codec->ch_layout);
    } else {
        av_channel_layout_default(&in_layout, state->codec->ch_layout.nb_channels > 0
                                                  ? state->codec->ch_layout.nb_channels
                                                  : 2);
    }
    if (in_layout.nb_channels <= 0) {
        av_channel_layout_default(&in_layout, 2);
    }

    err = swr_alloc_set_opts2(
        &state->swr,
        &out_layout, AV_SAMPLE_FMT_FLT, state->dec_rate,
        &in_layout, state->codec->sample_fmt, state->dec_rate,
        0, nullptr);
    av_channel_layout_uninit(&in_layout);
    if (err < 0 || !state->swr) {
        TF_LOGW("swr_alloc_set_opts2: %s", AvErr(err));
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }
    err = swr_init(state->swr);
    if (err < 0) {
        TF_LOGW("swr_init: %s", AvErr(err));
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }

    state->packet = av_packet_alloc();
    state->frame = av_frame_alloc();
    if (!state->packet || !state->frame) {
        ffmpeg_ = std::move(state);
        CloseFfmpeg();
        return false;
    }

    source_rate_.store(state->src_rate, std::memory_order_release);
    sample_rate_.store(state->src_rate, std::memory_order_release);
    channels_.store(kEngineChannels, std::memory_order_release);
    dsd_.store(state->dsd, std::memory_order_release);

    if (duration_ms_.load(std::memory_order_relaxed) <= 0) {
        int64_t ms = 0;
        if (state->fmt->duration != AV_NOPTS_VALUE && state->fmt->duration > 0) {
            ms = state->fmt->duration / (AV_TIME_BASE / 1000);
        } else if (stream->duration != AV_NOPTS_VALUE && stream->duration > 0) {
            ms = static_cast<int64_t>(
                stream->duration * av_q2d(stream->time_base) * 1000.0);
        }
        if (ms > 0) {
            duration_ms_.store(ms, std::memory_order_release);
        }
    }

    TF_LOGI("FFmpeg stream: codec=%s rate=%d ch=%d fmt=%s duration_ms=%lld",
            decoder->name,
            state->src_rate,
            state->codec->ch_layout.nb_channels,
            av_get_sample_fmt_name(state->codec->sample_fmt)
                ? av_get_sample_fmt_name(state->codec->sample_fmt)
                : "?",
            static_cast<long long>(duration_ms_.load(std::memory_order_relaxed)));

    ffmpeg_ = std::move(state);
    return true;
#endif
}

void DecodeLane::SeekFfmpeg(int64_t source_frame) {
#if !defined(TF_HAVE_FFMPEG)
    (void)source_frame;
#else
    if (!ffmpeg_ || !ffmpeg_->fmt || ffmpeg_->stream_index < 0) return;
    AVStream* stream = ffmpeg_->fmt->streams[ffmpeg_->stream_index];
    const int dec_rate = ffmpeg_->dec_rate > 0 ? ffmpeg_->dec_rate : 48000;
    const int64_t target = (source_frame < 0 ? 0 : source_frame) * ffmpeg_->factor;
    // §8.4 R8.4-05: land at or before target − codec pre-roll, then discard by pts.
    int64_t preroll = 0;
    if (ffmpeg_->codec) {
        switch (ffmpeg_->codec->codec_id) {
            case AV_CODEC_ID_OPUS: preroll = 3840LL * dec_rate / 48000; break;  // 80 ms
            case AV_CODEC_ID_MP3:
            case AV_CODEC_ID_MP2: preroll = 2 * 1152; break;
            default:
                preroll = ffmpeg_->codec->frame_size > 0 ? ffmpeg_->codec->frame_size : 4096;
                break;
        }
    }
    const int64_t land = target - preroll > 0 ? target - preroll : 0;
    const int64_t ts = av_rescale_q(land, AVRational{1, dec_rate}, stream->time_base) + ffmpeg_->start_pts;
    const int err = av_seek_frame(ffmpeg_->fmt, ffmpeg_->stream_index, ts, AVSEEK_FLAG_BACKWARD);
    if (err < 0) {
        TF_LOGW("av_seek_frame: %s", AvErr(err));
    }
    if (ffmpeg_->codec) avcodec_flush_buffers(ffmpeg_->codec);
    if (ffmpeg_->swr) swr_convert(ffmpeg_->swr, nullptr, 0, nullptr, 0);
    ffmpeg_->pending.clear();
    ffmpeg_->pending_off = 0;
    ffmpeg_->next_sample = -1;
    ffmpeg_->trim_to = target;
    ffmpeg_->reached_end = false;
    if (ffmpeg_->dsd) ffmpeg_->dsd_cond.Reset();
    eos_.store(false, std::memory_order_release);
#endif
}

void DecodeLane::DecodeFfmpegChunk() {
#if !defined(TF_HAVE_FFMPEG)
    return;
#else
    if (!ffmpeg_ || !ffmpeg_->fmt || !ffmpeg_->codec || !ffmpeg_->swr) {
        eos_.store(true, std::memory_order_release);
        return;
    }

    // Drain pending float samples first.
    if (ffmpeg_->pending_off < ffmpeg_->pending.size()) {
        const size_t left = ffmpeg_->pending.size() - ffmpeg_->pending_off;
        const size_t n = std::min(left, static_cast<size_t>(2048 * kEngineChannels));
        if (!PushSourceInterleaved(ffmpeg_->pending.data() + ffmpeg_->pending_off, n)) {
            return;  // worker stopping
        }
        ffmpeg_->pending_off += n;
        if (ffmpeg_->pending_off >= ffmpeg_->pending.size()) {
            ffmpeg_->pending.clear();
            ffmpeg_->pending_off = 0;
        }
        return;
    }

    AVStream* const stream = ffmpeg_->fmt->streams[ffmpeg_->stream_index];
    const int64_t end_frame = end_frame_.load(std::memory_order_acquire);
    const int64_t end_dec = end_frame >= 0 ? end_frame * ffmpeg_->factor : -1;

    auto push_pcm = [&](const float* samples, size_t sample_count) -> bool {
        if (!ffmpeg_->dsd) return PushSourceInterleaved(samples, sample_count);
        ffmpeg_->dsd_out.clear();
        ffmpeg_->dsd_cond.Process(samples, sample_count / kEngineChannels, ffmpeg_->dsd_out);
        return ffmpeg_->dsd_out.empty() || PushSourceInterleaved(ffmpeg_->dsd_out.data(), ffmpeg_->dsd_out.size());
    };

    auto flush_dsd_tail = [&]() {
        if (!ffmpeg_->dsd) return;
        ffmpeg_->dsd_out.clear();
        ffmpeg_->dsd_cond.Flush(ffmpeg_->dsd_out);
        if (!ffmpeg_->dsd_out.empty()) PushSourceInterleaved(ffmpeg_->dsd_out.data(), ffmpeg_->dsd_out.size());
    };

    auto convert_frame = [&](AVFrame* frame) -> bool {
        if (ffmpeg_->reached_end || frame->nb_samples <= 0) return true;
        const int dec_rate = ffmpeg_->dec_rate > 0 ? ffmpeg_->dec_rate : 48000;
        // First sample index of this frame: from its timestamp when present,
        // else counted forward from the previous frame (or the seek landing).
        int64_t first = ffmpeg_->next_sample;
        if (frame->best_effort_timestamp != AV_NOPTS_VALUE) {
            first = av_rescale_q(frame->best_effort_timestamp - ffmpeg_->start_pts, stream->time_base,
                                 AVRational{1, dec_rate});
        } else if (first < 0) {
            first = ffmpeg_->trim_to >= 0 ? ffmpeg_->trim_to : 0;
        }
        const int nb = frame->nb_samples;
        ffmpeg_->next_sample = first + nb;
        int skip = 0;
        if (ffmpeg_->trim_to >= 0) {
            if (first < ffmpeg_->trim_to) {
                const int64_t need = ffmpeg_->trim_to - first;
                skip = need >= nb ? nb : static_cast<int>(need);
            }
            if (first + nb >= ffmpeg_->trim_to) ffmpeg_->trim_to = -1;
        }
        if (skip >= nb) return true;  // entirely before the seek target
        int count = nb - skip;
        if (end_dec >= 0) {
            const int64_t out_first = first + skip;
            if (out_first >= end_dec) {
                ffmpeg_->reached_end = true;
                return true;
            }
            if (out_first + count >= end_dec) {
                count = static_cast<int>(end_dec - out_first);
                ffmpeg_->reached_end = true;
            }
        }

        // Offset the input planes by [skip] samples (sample-accurate trim).
        const AVSampleFormat fmt = static_cast<AVSampleFormat>(frame->format);
        const int bps = av_get_bytes_per_sample(fmt);
        const int channels = frame->ch_layout.nb_channels > 0 ? frame->ch_layout.nb_channels : 1;
        constexpr int kMaxPlanes = 64;
        const uint8_t* in_planes[kMaxPlanes] = {};
        if (av_sample_fmt_is_planar(fmt)) {
            const int planes = channels < kMaxPlanes ? channels : kMaxPlanes;
            for (int p = 0; p < planes; ++p) in_planes[p] = frame->extended_data[p] + static_cast<size_t>(skip) * bps;
        } else {
            in_planes[0] = frame->extended_data[0] + static_cast<size_t>(skip) * bps * channels;
        }

        const int out_samples = swr_get_out_samples(ffmpeg_->swr, count);
        if (out_samples <= 0) return true;
        if (decode_scratch_.size() < static_cast<size_t>(out_samples) * kEngineChannels + 64) {
            decode_scratch_.resize(static_cast<size_t>(out_samples) * kEngineChannels + 64);
        }
        uint8_t* out_planes[1] = {
            reinterpret_cast<uint8_t*>(decode_scratch_.data())};
        const int converted = swr_convert(ffmpeg_->swr, out_planes, out_samples, in_planes, count);
        if (converted < 0) {
            TF_LOGW("swr_convert: %s", AvErr(converted));
            // §8.3b R8.3b-05 (BN-231/BN-234): terminal like the read/send/receive errors, so
            // the engine cuts to the next item now instead of at the song's natural end.
            decode_failed_.store(true, std::memory_order_release);
            eos_.store(true, std::memory_order_release);
            return false;
        }
        if (converted == 0) return true;
        return push_pcm(decode_scratch_.data(), static_cast<size_t>(converted) * kEngineChannels);
    };

    auto finish_at_window_end = [&]() -> bool {
        if (!ffmpeg_->reached_end) return false;
        flush_dsd_tail();
        FlushResamplerToRing();
        eos_.store(true, std::memory_order_release);
        return true;
    };

    // Read and decode until we produce at least one chunk or hit EOS.
    for (int attempts = 0; attempts < 32; ++attempts) {
        if (!worker_run_.load(std::memory_order_acquire)) return;

        int err = av_read_frame(ffmpeg_->fmt, ffmpeg_->packet);
        if (err == AVERROR_EOF) {
            // Flush decoder.
            avcodec_send_packet(ffmpeg_->codec, nullptr);
            while (true) {
                err = avcodec_receive_frame(ffmpeg_->codec, ffmpeg_->frame);
                if (err == AVERROR_EOF || err == AVERROR(EAGAIN)) break;
                if (err < 0) {
                    eos_.store(true, std::memory_order_release);
                    return;
                }
                if (!convert_frame(ffmpeg_->frame)) {
                    av_frame_unref(ffmpeg_->frame);
                    return;
                }
                av_frame_unref(ffmpeg_->frame);
            }
            // Flush resampler delay.
            uint8_t* out_planes[1] = {
                reinterpret_cast<uint8_t*>(decode_scratch_.data())};
            if (decode_scratch_.size() < 4096 * kEngineChannels) {
                decode_scratch_.resize(4096 * kEngineChannels);
            }
            const int flushed = swr_convert(ffmpeg_->swr, out_planes, 4096, nullptr, 0);
            if (flushed > 0 && !ffmpeg_->reached_end) {
                push_pcm(decode_scratch_.data(), static_cast<size_t>(flushed) * kEngineChannels);
            }
            flush_dsd_tail();
            FlushResamplerToRing();
            eos_.store(true, std::memory_order_release);
            return;
        }
        if (err < 0) {
            TF_LOGW("av_read_frame: %s", AvErr(err));
            decode_failed_.store(true, std::memory_order_release);
            eos_.store(true, std::memory_order_release);
            return;
        }

        if (ffmpeg_->packet->stream_index != ffmpeg_->stream_index) {
            av_packet_unref(ffmpeg_->packet);
            continue;
        }

        err = avcodec_send_packet(ffmpeg_->codec, ffmpeg_->packet);
        av_packet_unref(ffmpeg_->packet);
        if (err < 0) {
            TF_LOGW("avcodec_send_packet: %s", AvErr(err));
            decode_failed_.store(true, std::memory_order_release);
            eos_.store(true, std::memory_order_release);
            return;
        }

        bool produced = false;
        while (true) {
            err = avcodec_receive_frame(ffmpeg_->codec, ffmpeg_->frame);
            if (err == AVERROR(EAGAIN) || err == AVERROR_EOF) break;
            if (err < 0) {
                // §8.3b R8.3b-05 (BN-231): a decode error is terminal for the lane, like the
                // read/send paths. What is already decoded still plays; then the engine cuts
                // to the next item (it joins at the last decoded sample).
                TF_LOGW("avcodec_receive_frame: %s", AvErr(err));
                decode_failed_.store(true, std::memory_order_release);
                FlushResamplerToRing();
                eos_.store(true, std::memory_order_release);
                return;
            }
            if (!convert_frame(ffmpeg_->frame)) {
                av_frame_unref(ffmpeg_->frame);
                return;
            }
            av_frame_unref(ffmpeg_->frame);
            produced = true;
            if (ffmpeg_->reached_end) break;
        }
        if (finish_at_window_end()) return;
        if (produced) return;
    }
#endif
}

void DecodeLane::CloseFfmpeg() {
#if defined(TF_HAVE_FFMPEG)
    if (!ffmpeg_) return;
    if (ffmpeg_->swr) {
        swr_free(&ffmpeg_->swr);
    }
    if (ffmpeg_->frame) {
        av_frame_free(&ffmpeg_->frame);
    }
    if (ffmpeg_->packet) {
        av_packet_free(&ffmpeg_->packet);
    }
    if (ffmpeg_->codec) {
        avcodec_free_context(&ffmpeg_->codec);
    }
    if (ffmpeg_->fmt) {
        // Custom IO: detach so avformat doesn't double-free incorrectly.
        // avformat_close_input frees pb if custom? Safer to close manually.
        AVIOContext* pb = ffmpeg_->fmt->pb;
        ffmpeg_->fmt->pb = nullptr;
        avformat_close_input(&ffmpeg_->fmt);
        if (pb) {
            // avio_context_free frees buffer allocated with av_malloc.
            avio_context_free(&pb);
        }
        ffmpeg_->avio = nullptr;
    } else if (ffmpeg_->avio) {
        avio_context_free(&ffmpeg_->avio);
    }
    if (ffmpeg_->avio_buf) {
        av_free(ffmpeg_->avio_buf);
        ffmpeg_->avio_buf = nullptr;
    }
    ffmpeg_.reset();
#endif
}

void DecodeLane::CloseBackend() {
    CloseFfmpeg();
    wav_ = WavState{};
    resampler_.Reset();
}

}  // namespace trackforge
