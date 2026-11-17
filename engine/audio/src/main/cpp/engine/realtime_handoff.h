#pragma once
#include <atomic>
#include <mutex>
#include <thread>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <string>

namespace trackforge {
inline thread_local bool realtimeThread = false;
inline std::atomic<int64_t> callbackCount{0}, callbackMaxNs{0}, callbackUnderruns{0}, callbackBlockingWork{0};
// Callbacks that output silence because a control-thread publication held the gate.
inline std::atomic<int64_t> callbackGateSkips{0};
// Control-side RealtimeGate publications, every gate (diagnostic; host tests assert
// that asynchronous housekeeping such as lane retirement never publishes, BN-180).
inline std::atomic<int64_t> gatePublications{0};
// Callbacks held silent at a gapless join because the incoming lane was not ready
// (R8.3-05): the transport clock did not advance. Also counted in callbackUnderruns.
inline std::atomic<int64_t> callbackJoinUnderruns{0};
// SongFrontEnd stretch resets run on the audio thread (§8.10 discontinuity/Stop
// only; a crossfade promotion or cancel never resets on the callback, R8.1-01).
inline std::atomic<int64_t> callbackFrontResets{0};
// Window-end changes that re-decoded a lane which had not sounded yet (diagnostic).
inline std::atomic<int64_t> windowRedecodes{0};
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
            gatePublications.fetch_add(1, std::memory_order_relaxed);
            gate_.state_.fetch_or(writer, std::memory_order_acq_rel);
            while (gate_.state_.load(std::memory_order_acquire) != writer) std::this_thread::yield();
        }
        ~Write() { gate_.state_.fetch_and(~writer, std::memory_order_release); }
    };
};

// A string owned by serialized writers (control threads under the gate, or the
// callback during promotion) whose latest value polled getters read lock-free
// through a seqlock mirror. Writers never wait for readers and readers never
// take the realtime gate, so 10 Hz URI polling cannot make the callback skip.
// clear()/swap() do not allocate and are callback-safe; assignment from text may
// allocate and is for control threads only.
class PublishedText {
public:
    static constexpr size_t kCapacity = 4096;

    PublishedText() = default;
    PublishedText(const PublishedText&) = delete;
    PublishedText& operator=(const PublishedText& other) {
        if (this != &other) { value_ = other.value_; Publish(); }
        return *this;
    }
    PublishedText& operator=(const std::string& text) { value_ = text; Publish(); return *this; }
    PublishedText& operator=(const char* text) { value_ = text ? text : ""; Publish(); return *this; }

    void clear() { value_.clear(); Publish(); }
    void swap(PublishedText& other) { value_.swap(other.value_); Publish(); other.Publish(); }
    void swap(std::string& other) { value_.swap(other); Publish(); }

    const char* c_str() const { return value_.c_str(); }
    const std::string& str() const { return value_; }
    bool empty() const { return value_.empty(); }

    /** Any thread: consistent copy of the last published value. */
    std::string Read() const {
        char local[kCapacity];
        for (;;) {
            const uint32_t before = seq_.load(std::memory_order_acquire);
            if (before & 1u) { std::this_thread::yield(); continue; }
            const uint32_t n = len_.load(std::memory_order_relaxed);
            for (uint32_t i = 0; i < n; ++i) local[i] = buf_[i].load(std::memory_order_relaxed);
            std::atomic_thread_fence(std::memory_order_acquire);
            if (seq_.load(std::memory_order_relaxed) == before) return std::string(local, n);
        }
    }

private:
    void Publish() {
        const uint32_t s = seq_.load(std::memory_order_relaxed);
        seq_.store(s + 1u, std::memory_order_relaxed);
        std::atomic_thread_fence(std::memory_order_release);
        const size_t n = value_.size() < kCapacity ? value_.size() : kCapacity;
        for (size_t i = 0; i < n; ++i) buf_[i].store(value_[i], std::memory_order_relaxed);
        len_.store(static_cast<uint32_t>(n), std::memory_order_relaxed);
        seq_.store(s + 2u, std::memory_order_release);
    }

    std::string value_;
    std::atomic<uint32_t> seq_{0};
    std::atomic<uint32_t> len_{0};
    std::atomic<char> buf_[kCapacity]{};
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
