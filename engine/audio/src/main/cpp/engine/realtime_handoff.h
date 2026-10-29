#pragma once
#include <atomic>
#include <mutex>
#include <thread>
#include <chrono>

namespace trackforge {
inline thread_local bool realtimeThread = false;
inline std::atomic<int64_t> callbackCount{0}, callbackMaxNs{0}, callbackUnderruns{0}, callbackBlockingWork{0};
inline void NonRealtimeWork() { if (realtimeThread) callbackBlockingWork.fetch_add(1, std::memory_order_relaxed); }
class RealtimeScope {
    std::chrono::steady_clock::time_point start_ = std::chrono::steady_clock::now();
public:
    RealtimeScope() { realtimeThread = true; }
    ~RealtimeScope() {
        const auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - start_).count();
        auto previous = callbackMaxNs.load(std::memory_order_relaxed);
        while (previous < ns && !callbackMaxNs.compare_exchange_weak(previous, ns, std::memory_order_relaxed)) {}
        callbackCount.fetch_add(1, std::memory_order_relaxed);
        realtimeThread = false;
    }
};
// One callback reader, serialized non-realtime writers. The callback never waits:
// it outputs silence if a publication/reset is in progress. A writer waits only
// for readers already in flight; new readers cannot starve it.
class RealtimeGate {
    std::atomic<unsigned> state_{0};
    static constexpr unsigned writer = 1u << 31;
public:
    class Read {
        RealtimeGate& gate_; bool entered_;
    public:
        explicit Read(RealtimeGate& gate) : gate_(gate), entered_(!(gate_.state_.fetch_add(1, std::memory_order_acq_rel) & writer)) {
            if (!entered_) gate_.state_.fetch_sub(1, std::memory_order_release);
        }
        ~Read() { if (entered_) gate_.state_.fetch_sub(1, std::memory_order_release); }
        explicit operator bool() const { return entered_; }
    };
    class Write {
        RealtimeGate& gate_;
    public:
        explicit Write(RealtimeGate& gate) : gate_(gate) {
            NonRealtimeWork();
            gate_.state_.fetch_or(writer, std::memory_order_acq_rel);
            while (gate_.state_.load(std::memory_order_acquire) != writer) std::this_thread::yield();
        }
        ~Write() { gate_.state_.fetch_and(~writer, std::memory_order_release); }
    };
};

// Bounded latest-value mailbox for settings, with three exclusively owned slots.
// Producers serialize with each other, never with the callback. Superseded
// settings coalesce; transport commands do not use this mailbox.
template<class T> class LatestValue {
    T slots_[3]{};
    unsigned back_ = 2, front_ = 0;
    std::atomic<unsigned> middle_{1};
    std::mutex producer_;
public:
    void Publish(const T& value) {
        NonRealtimeWork();
        std::lock_guard<std::mutex> lock(producer_);
        slots_[back_] = value;
        back_ = middle_.exchange(back_ | 4, std::memory_order_acq_rel) & 3;
    }
    bool Consume(T& value) {
        if (!(middle_.load(std::memory_order_acquire) & 4)) return false;
        front_ = middle_.exchange(front_, std::memory_order_acq_rel) & 3;
        value = slots_[front_];
        return true;
    }
};
}
