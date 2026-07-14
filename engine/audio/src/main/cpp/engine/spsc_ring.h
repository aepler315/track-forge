#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace trackforge {

/**
 * Single-producer / single-consumer lock-free ring of float32 samples (§8.3).
 * Capacity must be a power of two. Indices count samples (not frames).
 *
 * Producer = decode worker; consumer = Oboe callback. No locks, no alloc after
 * construction — safe for the real-time path on the consumer side.
 */
class SpscRing {
public:
    explicit SpscRing(size_t capacity_pow2)
        : capacity_(NextPow2(capacity_pow2 < 2 ? 2 : capacity_pow2)),
          mask_(capacity_ - 1),
          storage_(capacity_, 0.0f) {}

    size_t capacity() const { return capacity_; }

    size_t available_read() const {
        const size_t w = write_.load(std::memory_order_acquire);
        const size_t r = read_.load(std::memory_order_relaxed);
        return w - r;
    }

    size_t available_write() const {
        return capacity_ - available_read();
    }

    /** Push up to [count] samples; returns how many were written. */
    size_t push(const float* src, size_t count) {
        const size_t space = available_write();
        const size_t n = count < space ? count : space;
        if (n == 0) return 0;
        const size_t w = write_.load(std::memory_order_relaxed);
        const size_t first = n < (capacity_ - (w & mask_)) ? n : (capacity_ - (w & mask_));
        std::memcpy(storage_.data() + (w & mask_), src, first * sizeof(float));
        if (n > first) {
            std::memcpy(storage_.data(), src + first, (n - first) * sizeof(float));
        }
        write_.store(w + n, std::memory_order_release);
        return n;
    }

    /** Pop up to [count] samples into [dst]; returns how many were read. */
    size_t pop(float* dst, size_t count) {
        const size_t avail = available_read();
        const size_t n = count < avail ? count : avail;
        if (n == 0) return 0;
        const size_t r = read_.load(std::memory_order_relaxed);
        const size_t first = n < (capacity_ - (r & mask_)) ? n : (capacity_ - (r & mask_));
        std::memcpy(dst, storage_.data() + (r & mask_), first * sizeof(float));
        if (n > first) {
            std::memcpy(dst + first, storage_.data(), (n - first) * sizeof(float));
        }
        read_.store(r + n, std::memory_order_release);
        return n;
    }

    void clear() {
        // Only safe when producer and consumer are paused/joined.
        read_.store(0, std::memory_order_relaxed);
        write_.store(0, std::memory_order_relaxed);
    }

private:
    static size_t NextPow2(size_t v) {
        size_t p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    const size_t capacity_;
    const size_t mask_;
    std::vector<float> storage_;
    std::atomic<size_t> write_{0};
    std::atomic<size_t> read_{0};
};

}  // namespace trackforge
