#pragma once
// Host stub of the Oboe 1.9 API surface the engine uses. Names and enum values
// mirror oboe/Definitions.h; behaviour is scriptable for tests.
#include <memory>
#include <atomic>
#include <cstdint>
#include <set>
#include <ctime>
#ifndef CLOCK_MONOTONIC
#define CLOCK_MONOTONIC 1
#endif
namespace oboe {
constexpr int32_t kUnspecified = 0;
enum class DataCallbackResult { Continue };
enum class Direction { Output };
enum class PerformanceMode { None = 10, PowerSaving = 11, LowLatency = 12 };
enum class SharingMode { Shared };
enum class AudioFormat { Invalid = -1, Unspecified = 0, I16 = 1, Float = 2, I24 = 3, I32 = 4 };
enum class Result { OK, ErrorInternal, ErrorDisconnected = -899, ErrorInvalidState = -895 };
enum class StreamState { Uninitialized = 0, Open = 2, Starting = 3, Started = 4, Pausing = 5, Paused = 6, Stopping = 9, Stopped = 10, Closed = 12 };
template <typename T> class ResultWithValue {
public:
 ResultWithValue(T value) : value_(value) {}
 ResultWithValue(Result error) : value_(), error_(error) {}
 T value() const { return value_; }
 Result error() const { return error_; }
private:
 T value_;
 Result error_ = Result::OK;
};
/** Oboe's FrameTimestamp: the frame presented at CLOCK_MONOTONIC [timestamp] ns. */
struct FrameTimestamp { int64_t position = 0; int64_t timestamp = 0; };
class AudioStream;
struct AudioStreamDataCallback { virtual ~AudioStreamDataCallback() = default; virtual DataCallbackResult onAudioReady(AudioStream*, void*, int32_t) = 0; };
struct AudioStreamErrorCallback {
 virtual ~AudioStreamErrorCallback() = default;
 virtual bool onError(AudioStream*, Result) { return false; }
 virtual void onErrorBeforeClose(AudioStream*, Result) {}
 virtual void onErrorAfterClose(AudioStream*, Result) {}
};
inline std::atomic<AudioStreamDataCallback*> callback{nullptr};
inline std::atomic<AudioStreamErrorCallback*> errorCallback{nullptr};
inline bool failOpen = false, failStart = false;
/** Rates whose open fails (scripted route limitations). */
inline std::set<int> failRates;
/** Rate the "device" picks for kUnspecified. */
inline int nativeRate = 48000;
inline int opens = 0;
/** When set, the "device" grants PerformanceMode::None whatever was requested. */
inline bool grantNoPerfMode = false;
/** BN-216: when set, requestStart on a started stream fails with ErrorInvalidState, as AAudio does. */
inline bool rejectRestart = false;
/** §8.3a scripted presentation timestamp (stream frame, CLOCK_MONOTONIC ns); off = ErrorInvalidState. */
inline bool timestampAvailable = false;
inline int64_t timestampFrame = 0, timestampNs = 0;
class AudioStream {
public:
 int rate = 48000;
 AudioFormat format = AudioFormat::Float;
 PerformanceMode perf = PerformanceMode::None;
 int burst = 192, capacity = 4096, bufferSize = 384;
 int getSampleRate() { return rate; }
 int getChannelCount() { return 2; }
 AudioFormat getFormat() const { return format; }
 PerformanceMode getPerformanceMode() const { return perf; }
 int32_t getFramesPerBurst() const { return burst; }
 int32_t getBufferSizeInFrames() { return bufferSize; }
 int32_t getBufferCapacityInFrames() const { return capacity; }
 ResultWithValue<int32_t> setBufferSizeInFrames(int32_t n) { bufferSize = n > capacity ? capacity : n; return ResultWithValue<int32_t>(bufferSize); }
 StreamState state = StreamState::Open;
 StreamState getState() const { return state; }
 Result requestStart() {
  if (failStart) return Result::ErrorInternal;
  if (rejectRestart && state == StreamState::Started) return Result::ErrorInvalidState;
  state = StreamState::Started;
  return Result::OK;
 }
 Result requestPause() { state = StreamState::Paused; return Result::OK; }
 ResultWithValue<FrameTimestamp> getTimestamp(int /*clockId*/) {
  if (!timestampAvailable) return ResultWithValue<FrameTimestamp>(Result::ErrorInvalidState);
  return ResultWithValue<FrameTimestamp>(FrameTimestamp{timestampFrame, timestampNs});
 }
 Result stop() { return Result::OK; }
 Result close() { return Result::OK; }
};
class AudioStreamBuilder {
 int rate = 0;
 AudioFormat format = AudioFormat::Float;
 PerformanceMode perf = PerformanceMode::None;
public:
 AudioStreamBuilder* setDirection(Direction) { return this; }
 AudioStreamBuilder* setPerformanceMode(PerformanceMode p) { perf = p; return this; }
 AudioStreamBuilder* setSharingMode(SharingMode) { return this; }
 AudioStreamBuilder* setFormat(AudioFormat f) { format = f; return this; }
 AudioStreamBuilder* setChannelCount(int) { return this; }
 AudioStreamBuilder* setSampleRate(int r) { rate = r; return this; }
 AudioStreamBuilder* setDataCallback(AudioStreamDataCallback* c) { callback = c; return this; }
 AudioStreamBuilder* setErrorCallback(AudioStreamErrorCallback* c) { errorCallback = c; return this; }
 Result openStream(std::shared_ptr<AudioStream>& s) {
  if (failOpen || failRates.count(rate)) return Result::ErrorInternal;
  s = std::make_shared<AudioStream>();
  s->rate = rate == kUnspecified ? nativeRate : rate;
  s->format = format;
  s->perf = grantNoPerfMode ? PerformanceMode::None : perf;
  ++opens;
  return Result::OK;
 }
};
}
