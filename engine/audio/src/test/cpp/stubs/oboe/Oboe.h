#pragma once
#include <memory>
#include <atomic>
namespace oboe {
enum class DataCallbackResult { Continue };
enum class Direction { Output };
enum class PerformanceMode { LowLatency };
enum class SharingMode { Shared };
enum class AudioFormat { Float };
enum class Result { OK, ErrorInternal };
class AudioStream;
struct AudioStreamDataCallback { virtual ~AudioStreamDataCallback() = default; virtual DataCallbackResult onAudioReady(AudioStream*, void*, int32_t) = 0; };
inline std::atomic<AudioStreamDataCallback*> callback{nullptr};
inline bool failOpen = false, failStart = false;
class AudioStream {
public:
 int rate = 48000;
 int getSampleRate() { return rate; }
 int getChannelCount() { return 2; }
 Result requestStart() { return failStart ? Result::ErrorInternal : Result::OK; }
 Result requestPause() { return Result::OK; }
 Result stop() { return Result::OK; }
 Result close() { return Result::OK; }
};
class AudioStreamBuilder {
 int rate = 48000;
public:
 AudioStreamBuilder* setDirection(Direction) { return this; }
 AudioStreamBuilder* setPerformanceMode(PerformanceMode) { return this; }
 AudioStreamBuilder* setSharingMode(SharingMode) { return this; }
 AudioStreamBuilder* setFormat(AudioFormat) { return this; }
 AudioStreamBuilder* setChannelCount(int) { return this; }
 AudioStreamBuilder* setSampleRate(int r) { rate = r; return this; }
 AudioStreamBuilder* setDataCallback(AudioStreamDataCallback* c) { callback = c; return this; }
 Result openStream(std::shared_ptr<AudioStream>& s) { if (failOpen) return Result::ErrorInternal; s = std::make_shared<AudioStream>(); s->rate = rate; return Result::OK; }
};
}
