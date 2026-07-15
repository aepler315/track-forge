#include "trackforge_engine.h"
#include "decode_lane.h"

#include <oboe/Oboe.h>

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

namespace trackforge {

const char* EngineVersion() {
    return "0.4.0-m1-dsp";
}

// --- Engine::Impl -------------------------------------------------------------

class Engine::Impl : public oboe::AudioStreamDataCallback {
public:
    Impl() = default;

    ~Impl() {
        CloseStream();
        lane_.Release();
    }

    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        StopDecodeUnlocked();
        prepared_uri_ = uri ? uri : "";
        duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
        // No fd yet — silence clock only (Kotlin may follow with PrepareFd).
        lane_.Release();
        has_lane_.store(false, std::memory_order_release);
    }

    void PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        StopDecodeUnlocked();
        prepared_uri_ = uri ? uri : "";
        duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);

        const bool opened = lane_.Open(fd, prepared_uri_.c_str(), duration_ms, start_position_ms);
        has_lane_.store(true, std::memory_order_release);
        // Prefer tag duration; fall back to file-derived (WAV interim) when tags were empty.
        if (duration_ms_.load(std::memory_order_relaxed) <= 0) {
            const int64_t from_file = lane_.DurationMs();
            if (from_file > 0) {
                duration_ms_.store(from_file, std::memory_order_release);
            }
        }
        (void)opened;

        // Match Oboe to the file source rate when known (§8.6 match-source policy).
        // If the device opens at a different rate, soxr resamples the lane to the stream.
        const int rate = lane_.SourceSampleRate();
        if (rate > 0) {
            desired_sample_rate_ = rate;
        }
        // Rebuild stream if rate/channel layout changed.
        if (stream_ && stream_->getSampleRate() != desired_sample_rate_) {
            CloseStreamUnlocked();
        }

        const int64_t clamped = ClampMs(start_position_ms, duration_ms_.load(std::memory_order_relaxed));
        position_ms_.store(clamped, std::memory_order_release);
    }

    void Play() {
        ended_.store(false, std::memory_order_release);
        if (duration_ms_.load(std::memory_order_acquire) > 0 &&
            position_ms_.load(std::memory_order_acquire) >=
                duration_ms_.load(std::memory_order_acquire)) {
            // Restart from 0.
            Seek(0);
        }
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (!EnsureStreamLocked()) {
                return;
            }
            if (has_lane_.load(std::memory_order_acquire)) {
                lane_.Start();
            }
            playing_.store(true, std::memory_order_release);
            if (stream_) {
                stream_->requestStart();
            }
        }
    }

    void Pause() {
        playing_.store(false, std::memory_order_release);
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (has_lane_.load(std::memory_order_acquire)) {
                // Snapshot source-time, stop worker, re-seek so the ring does not
                // hold samples ahead of the reported position on the next Play.
                const int64_t pos = lane_.PositionMs();
                position_ms_.store(pos, std::memory_order_release);
                lane_.Stop();
                lane_.Seek(pos);
            }
        }
        if (stream_) {
            stream_->requestPause();
        }
    }

    void Seek(int64_t position_ms) {
        const int64_t duration = duration_ms_.load(std::memory_order_acquire);
        const int64_t clamped = ClampMs(position_ms, duration);
        position_ms_.store(clamped, std::memory_order_release);
        ended_.store(duration > 0 && clamped >= duration, std::memory_order_release);
        if (has_lane_.load(std::memory_order_acquire)) {
            lane_.Seek(clamped);
        }
    }

    void Release() {
        std::lock_guard<std::mutex> lock(mutex_);
        playing_.store(false, std::memory_order_release);
        StopDecodeUnlocked();
        CloseStreamUnlocked();
        lane_.Release();
        has_lane_.store(false, std::memory_order_release);
        prepared_uri_.clear();
        duration_ms_.store(0, std::memory_order_release);
        position_ms_.store(0, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
    }

    int64_t PositionMs() const {
        if (has_lane_.load(std::memory_order_acquire) && playing_.load(std::memory_order_acquire)) {
            return lane_.PositionMs();
        }
        return position_ms_.load(std::memory_order_acquire);
    }

    int64_t DurationMs() const {
        return duration_ms_.load(std::memory_order_acquire);
    }

    bool IsPlaying() const {
        return playing_.load(std::memory_order_acquire);
    }

    bool Ended() const {
        return ended_.load(std::memory_order_acquire);
    }

    const char* PreparedUri() const {
        return prepared_uri_.c_str();
    }

    bool EnsureStream() {
        std::lock_guard<std::mutex> lock(mutex_);
        return EnsureStreamLocked();
    }

    void CloseStream() {
        std::lock_guard<std::mutex> lock(mutex_);
        CloseStreamUnlocked();
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* /*stream*/,
        void* audioData,
        int32_t numFrames) override {
        auto* out = static_cast<float*>(audioData);
        const int channels = channel_count_;
        const size_t samples = static_cast<size_t>(numFrames) * static_cast<size_t>(channels);

        if (scratch_.size() < samples) {
            std::memset(out, 0, samples * sizeof(float));
        } else {
            if (has_lane_.load(std::memory_order_acquire) &&
                playing_.load(std::memory_order_acquire)) {
                lane_.PullInterleaved(scratch_.data(), numFrames, channels);
            } else {
                std::memset(scratch_.data(), 0, samples * sizeof(float));
            }
            DspProcessBus(scratch_.data(), out, numFrames, channels);
        }

        if (!playing_.load(std::memory_order_acquire)) {
            return oboe::DataCallbackResult::Continue;
        }

        // Sync host-visible position from the lane (source-time) or advance silence clock.
        int64_t pos;
        if (has_lane_.load(std::memory_order_acquire)) {
            pos = lane_.PositionMs();
        } else {
            pos = position_ms_.load(std::memory_order_relaxed);
            pos += (static_cast<int64_t>(numFrames) * 1000) / sample_rate_;
        }
        position_ms_.store(pos, std::memory_order_release);

        const int64_t duration = duration_ms_.load(std::memory_order_acquire);
        const bool past_end = duration > 0 && pos >= duration;
        const bool drained =
            has_lane_.load(std::memory_order_acquire) &&
            lane_.Eos() &&
            // Treat as ended when EOS and we've reached/passed tag duration or duration unknown.
            (duration <= 0 || pos >= duration - 50);

        if (past_end || drained) {
            if (duration > 0) {
                position_ms_.store(duration, std::memory_order_release);
            }
            playing_.store(false, std::memory_order_release);
            ended_.store(true, std::memory_order_release);
        }
        return oboe::DataCallbackResult::Continue;
    }

private:
    static int64_t ClampMs(int64_t ms, int64_t duration) {
        if (ms < 0) return 0;
        if (duration > 0 && ms > duration) return duration;
        return ms;
    }

    void StopDecodeUnlocked() {
        lane_.Stop();
    }

    bool EnsureStreamLocked() {
        if (stream_) return true;

        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(kChannelCount)
            ->setSampleRate(desired_sample_rate_)
            ->setDataCallback(this);

        oboe::Result result = builder.openStream(stream_);
        if (result != oboe::Result::OK) {
            stream_.reset();
            return false;
        }
        sample_rate_ = stream_->getSampleRate() > 0 ? stream_->getSampleRate() : desired_sample_rate_;
        channel_count_ = stream_->getChannelCount() > 0 ? stream_->getChannelCount() : kChannelCount;
        // Align decode lane ring to the actual stream rate via soxr (§8.1 / §8.6).
        if (has_lane_.load(std::memory_order_relaxed)) {
            lane_.SetOutputRate(sample_rate_);
        }
        DspSetSampleRate(sample_rate_);
        const size_t pre = static_cast<size_t>(sample_rate_ / 50) * static_cast<size_t>(channel_count_);
        scratch_.assign(pre * 4, 0.0f);
        return true;
    }

    void CloseStreamUnlocked() {
        if (stream_) {
            stream_->stop();
            stream_->close();
            stream_.reset();
        }
    }

    static constexpr int32_t kChannelCount = 2;

    mutable std::mutex mutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    DecodeLane lane_;
    std::string prepared_uri_;
    std::atomic<int64_t> duration_ms_{0};
    std::atomic<int64_t> position_ms_{0};
    std::atomic<bool> playing_{false};
    std::atomic<bool> ended_{false};
    std::atomic<bool> has_lane_{false};
    int32_t sample_rate_ = 48000;
    int32_t desired_sample_rate_ = 48000;
    int32_t channel_count_ = kChannelCount;
    std::vector<float> scratch_;
};

// --- Engine facade ------------------------------------------------------------

Engine& Engine::Instance() {
    static Engine engine;
    return engine;
}

Engine::Impl& Engine::impl() {
    if (!impl_) {
        impl_ = new Impl();
    }
    return *impl_;
}

Engine::~Engine() {
    delete impl_;
    impl_ = nullptr;
}

void Engine::Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    impl().Prepare(uri, duration_ms, start_position_ms);
}

void Engine::PrepareFd(int fd, const char* uri, int64_t duration_ms, int64_t start_position_ms) {
    impl().PrepareFd(fd, uri, duration_ms, start_position_ms);
}

void Engine::Play() {
    impl().Play();
}

void Engine::Pause() {
    impl().Pause();
}

void Engine::Seek(int64_t position_ms) {
    impl().Seek(position_ms);
}

void Engine::Release() {
    impl().Release();
}

int64_t Engine::PositionMs() const {
    return const_cast<Engine*>(this)->impl().PositionMs();
}

int64_t Engine::DurationMs() const {
    return const_cast<Engine*>(this)->impl().DurationMs();
}

bool Engine::IsPlaying() const {
    return const_cast<Engine*>(this)->impl().IsPlaying();
}

bool Engine::Ended() const {
    return const_cast<Engine*>(this)->impl().Ended();
}

const char* Engine::PreparedUri() const {
    return const_cast<Engine*>(this)->impl().PreparedUri();
}

bool Engine::EnsureStream() {
    return impl().EnsureStream();
}

void Engine::CloseStream() {
    impl().CloseStream();
}

}  // namespace trackforge
