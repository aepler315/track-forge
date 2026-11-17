#pragma once

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <mutex>

namespace trackforge {

/**
 * §8.3b [R8.3b-01]/[R8.3b-02] engine → transport event types. The numeric values are the
 * JNI wire format (`TransportEvent.Type` in Kotlin mirrors them).
 */
enum class TransportEventType : int32_t {
    TrackBoundary = 1,       // token = incoming item; frame = its first audible sample
    EndOfStream = 2,         // token = item that ran out with nothing to join
    LoopWrap = 3,            // arg0 = wrap count
    CountInDone = 4,
    DecodeError = 5,         // token = failing item; arg0 = code; arg1 = source ms; arg2 = 1 when the engine cut to the next item
    Underrun = 6,            // arg0 = lane (−1: hold at a gapless join, 0: playback lanes); arg1 = silent frames (0 = started)
    StreamDisconnected = 7,  // arg0 = Oboe result
    StreamReopened = 8,      // arg0 = stream rate
    Discontinuity = 9,       // prepare (arg1 = 0) or seek (arg1 = 1); token = current item; arg0 = source ms
};

/**
 * One event. [frame] is the engine output-frame counter at the sample where the event
 * becomes audible at the output of the render path; [presentationNs] (CLOCK_MONOTONIC) is
 * filled in off the audio thread by the drainer from the stream timestamp (§8.3a), never
 * by the callback. [seq] orders events from both producers.
 */
struct TransportEvent {
    int64_t seq = 0;
    int32_t type = 0;
    int32_t reserved = 0;
    int64_t frame = 0;
    int64_t presentationNs = 0;
    int64_t token = 0;
    int64_t arg0 = 0;
    int64_t arg1 = 0;
    int64_t arg2 = 0;
};

/**
 * Lock-free single-producer / single-consumer ring of [TransportEvent] (§8.3b R8.3b-01).
 * Fixed array: no allocation, no locks, no syscalls on push, so the audio callback is the
 * producer. A full ring drops the new event and counts it (never blocks the callback).
 */
template <size_t Capacity>
class TransportEventRing {
    static_assert((Capacity & (Capacity - 1)) == 0, "capacity must be a power of two");

public:
    bool Push(const TransportEvent& e) {
        const uint64_t w = write_.load(std::memory_order_relaxed);
        if (w - read_.load(std::memory_order_acquire) >= Capacity) {
            dropped_.fetch_add(1, std::memory_order_relaxed);
            return false;
        }
        slots_[w & (Capacity - 1)] = e;
        write_.store(w + 1, std::memory_order_release);
        return true;
    }

    bool Pop(TransportEvent* e) {
        const uint64_t r = read_.load(std::memory_order_relaxed);
        if (r == write_.load(std::memory_order_acquire)) return false;
        *e = slots_[r & (Capacity - 1)];
        read_.store(r + 1, std::memory_order_release);
        return true;
    }

    /** Consumer side. */
    bool Peek(TransportEvent* e) const {
        const uint64_t r = read_.load(std::memory_order_relaxed);
        if (r == write_.load(std::memory_order_acquire)) return false;
        *e = slots_[r & (Capacity - 1)];
        return true;
    }

    uint64_t Dropped() const { return dropped_.load(std::memory_order_relaxed); }

private:
    std::array<TransportEvent, Capacity> slots_{};
    std::atomic<uint64_t> write_{0};
    std::atomic<uint64_t> read_{0};
    std::atomic<uint64_t> dropped_{0};
};

/**
 * Events raised by non-realtime threads (control calls, the Oboe error thread, stream
 * rebuilds). Fixed array behind a mutex: never touched by the callback.
 */
template <size_t Capacity>
class ControlEventQueue {
public:
    void Push(const TransportEvent& e) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (count_ == Capacity) {
            ++dropped_;
            return;
        }
        slots_[(head_ + count_) % Capacity] = e;
        ++count_;
    }

    bool Peek(TransportEvent* e) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (count_ == 0) return false;
        *e = slots_[head_];
        return true;
    }

    bool Pop(TransportEvent* e) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (count_ == 0) return false;
        *e = slots_[head_];
        head_ = (head_ + 1) % Capacity;
        --count_;
        return true;
    }

    uint64_t Dropped() {
        std::lock_guard<std::mutex> lock(mutex_);
        return dropped_;
    }

private:
    std::mutex mutex_;
    std::array<TransportEvent, Capacity> slots_{};
    size_t head_ = 0;
    size_t count_ = 0;
    uint64_t dropped_ = 0;
};

/**
 * §8.3a mapping from an engine output frame to its presentation time. [tsFrame]/[tsNs] is
 * the stream's latest (framePosition, CLOCK_MONOTONIC ns) timestamp in the stream's own
 * frame domain, [streamBase] the engine frame at which that stream started. Without a
 * valid timestamp (R8.3a-06 fallback 2): the event's offset from the frames written now,
 * plus the buffered frames, from [nowNs].
 */
inline int64_t PresentationNs(int64_t eventFrame, int rate, bool haveTimestamp, int64_t streamBase, int64_t tsFrame,
                              int64_t tsNs, int64_t framesWrittenNow, int64_t bufferedFrames, int64_t nowNs) {
    if (rate <= 0) return nowNs;
    const double nsPerFrame = 1e9 / static_cast<double>(rate);
    if (haveTimestamp && eventFrame >= streamBase) {
        const int64_t streamFrame = eventFrame - streamBase;
        return tsNs + static_cast<int64_t>(static_cast<double>(streamFrame - tsFrame) * nsPerFrame);
    }
    return nowNs + static_cast<int64_t>(static_cast<double>(eventFrame - framesWrittenNow + bufferedFrames) * nsPerFrame);
}

}  // namespace trackforge
