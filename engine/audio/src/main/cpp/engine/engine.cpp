#include "trackforge_engine.h"

#include <oboe/Oboe.h>

#include <atomic>
#include <cmath>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

namespace trackforge {

const char* EngineVersion() {
    return "0.1.0-m1";
}

// --- Engine::Impl -------------------------------------------------------------

class Engine::Impl : public oboe::AudioStreamDataCallback {
public:
    Impl() = default;

    ~Impl() {
        CloseStream();
    }

    void Prepare(const char* uri, int64_t duration_ms, int64_t start_position_ms) {
        std::lock_guard<std::mutex> lock(mutex_);
        prepared_uri_ = uri ? uri : "";
        duration_ms_.store(duration_ms < 0 ? 0 : duration_ms, std::memory_order_release);
        const int64_t clamped = start_position_ms < 0
            ? 0
            : (duration_ms > 0 && start_position_ms > duration_ms ? duration_ms : start_position_ms);
        position_frames_.store(MsToFrames(clamped), std::memory_order_release);
        playing_.store(false, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
    }

    void Play() {
        ended_.store(false, std::memory_order_release);
        if (duration_ms_.load(std::memory_order_acquire) > 0 &&
            FramesToMs(position_frames_.load(std::memory_order_acquire)) >=
                duration_ms_.load(std::memory_order_acquire)) {
            position_frames_.store(0, std::memory_order_release);
        }
        if (!EnsureStreamLocked()) {
            return;
        }
        playing_.store(true, std::memory_order_release);
        if (stream_) {
            stream_->requestStart();
        }
    }

    void Pause() {
        playing_.store(false, std::memory_order_release);
        if (stream_) {
            stream_->requestPause();
        }
    }

    void Seek(int64_t position_ms) {
        const int64_t duration = duration_ms_.load(std::memory_order_acquire);
        int64_t clamped = position_ms < 0 ? 0 : position_ms;
        if (duration > 0 && clamped > duration) clamped = duration;
        position_frames_.store(MsToFrames(clamped), std::memory_order_release);
        ended_.store(duration > 0 && clamped >= duration, std::memory_order_release);
    }

    void Release() {
        std::lock_guard<std::mutex> lock(mutex_);
        playing_.store(false, std::memory_order_release);
        CloseStreamUnlocked();
        prepared_uri_.clear();
        duration_ms_.store(0, std::memory_order_release);
        position_frames_.store(0, std::memory_order_release);
        ended_.store(false, std::memory_order_release);
    }

    int64_t PositionMs() const {
        return FramesToMs(position_frames_.load(std::memory_order_acquire));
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
        // Lifetime: stable until next Prepare/Release under the same Engine instance.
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

        // Until FFmpeg decode feeds a ring buffer, the lane emits digital silence through the
        // DSP bus so the output path, callback budget, and unity DSP stay exercised.
        if (scratch_.size() < samples) {
            // Oboe forbids alloc in the callback on some paths — grow once under lock is avoided
            // by pre-sizing in EnsureStream. Fall back to zero-fill if still short.
            std::memset(out, 0, samples * sizeof(float));
        } else {
            std::memset(scratch_.data(), 0, samples * sizeof(float));
            DspProcessBus(scratch_.data(), out, numFrames, channels);
        }

        if (!playing_.load(std::memory_order_acquire)) {
            return oboe::DataCallbackResult::Continue;
        }

        const int64_t duration_ms = duration_ms_.load(std::memory_order_acquire);
        const int64_t duration_frames = MsToFrames(duration_ms);
        int64_t pos = position_frames_.load(std::memory_order_relaxed);
        pos += numFrames;
        if (duration_frames > 0 && pos >= duration_frames) {
            pos = duration_frames;
            position_frames_.store(pos, std::memory_order_release);
            playing_.store(false, std::memory_order_release);
            ended_.store(true, std::memory_order_release);
        } else {
            position_frames_.store(pos, std::memory_order_release);
        }
        return oboe::DataCallbackResult::Continue;
    }

private:
    static constexpr int32_t kSampleRate = 48000;
    static constexpr int32_t kChannelCount = 2;

    int64_t MsToFrames(int64_t ms) const {
        return (ms * static_cast<int64_t>(sample_rate_)) / 1000;
    }

    int64_t FramesToMs(int64_t frames) const {
        if (sample_rate_ <= 0) return 0;
        return (frames * 1000) / static_cast<int64_t>(sample_rate_);
    }

    bool EnsureStreamLocked() {
        if (stream_) return true;

        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(kChannelCount)
            ->setSampleRate(kSampleRate)
            ->setDataCallback(this);

        oboe::Result result = builder.openStream(stream_);
        if (result != oboe::Result::OK) {
            stream_.reset();
            return false;
        }
        sample_rate_ = stream_->getSampleRate() > 0 ? stream_->getSampleRate() : kSampleRate;
        channel_count_ = stream_->getChannelCount() > 0 ? stream_->getChannelCount() : kChannelCount;
        // Pre-size scratch for ~20 ms so the callback never allocates.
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

    mutable std::mutex mutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    std::string prepared_uri_;
    std::atomic<int64_t> duration_ms_{0};
    std::atomic<int64_t> position_frames_{0};
    std::atomic<bool> playing_{false};
    std::atomic<bool> ended_{false};
    int32_t sample_rate_ = kSampleRate;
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
    // const_cast: lazy Impl init is logically non-mutating for callers.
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
