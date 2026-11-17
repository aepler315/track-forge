#pragma once

// §8.1 [R8.1-07] / §12 [R12-04] spectrum tap for the EQ editor's live spectrum overlay (BN-213).
//
// SpectrumTap is the audio-thread half. The callback writes a mono downmix of the bus signal
// (after EQ, reverb and spatial, before the limiter, the metronome and output gain) into a
// fixed ring of relaxed atomics with a monotonically increasing write index. Writing never
// blocks, never allocates and costs nothing while no consumer has enabled the tap (one relaxed
// load). The ring keeps the newest kCapacity samples; the reader never slows the writer.
//
// SpectrumAnalyzer is the reader half. A non-realtime thread copies the newest kFftSize samples
// (re-checking the writer's reservation so a window the writer lapped mid-copy, including a block
// stored but not yet published, is rejected), applies a
// Hann window, runs a radix-2 FFT and reduces the bins to log-spaced bands in dBFS. All of it
// runs off the audio thread, into buffers preallocated at construction.

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <complex>
#include <cstdint>
#include <vector>

namespace trackforge {

class SpectrumTap {
public:
    static constexpr int kCapacity = 8192;  // mono samples, power of two
    static constexpr uint64_t kMask = kCapacity - 1;

    /** Any thread: a consumer is visible (§8.9: the FFT runs only while one is). */
    void SetEnabled(bool on) { enabled_.store(on, std::memory_order_release); }
    bool Enabled() const { return enabled_.load(std::memory_order_acquire); }

    /** Audio thread. Interleaved [frames] x [channels]; realtime-safe. */
    void Write(const float* io, int frames, int channels, int sampleRate) {
        if (!enabled_.load(std::memory_order_relaxed) || io == nullptr || frames <= 0 || channels <= 0) return;
        if (sampleRate > 0 && rate_.load(std::memory_order_relaxed) != sampleRate) {
            rate_.store(sampleRate, std::memory_order_relaxed);
        }
        const uint64_t w = write_.load(std::memory_order_relaxed);
        // Seqlock reservation: announce the block before storing it, so a reader that copied any
        // of its samples also sees the reservation and rejects the window (reviewer fix, BN-213).
        reserve_.store(w + static_cast<uint64_t>(frames), std::memory_order_relaxed);
        std::atomic_thread_fence(std::memory_order_release);
        for (int i = 0; i < frames; ++i) {
            const float* f = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
            const float mono = channels >= 2 ? 0.5f * (f[0] + f[1]) : f[0];
            ring_[(w + static_cast<uint64_t>(i)) & kMask].store(mono, std::memory_order_relaxed);
        }
        write_.store(w + static_cast<uint64_t>(frames), std::memory_order_release);
    }

    /** Samples written since construction (reader side). */
    uint64_t Written() const { return write_.load(std::memory_order_acquire); }
    int SampleRate() const { return rate_.load(std::memory_order_relaxed); }

    /**
     * Reader thread: copies the newest [n] (≤ kCapacity) samples, oldest first, into [dst].
     * False when fewer than [n] samples exist or the writer lapped the window during the copy.
     */
    bool Snapshot(float* dst, int n) const {
        if (dst == nullptr || n <= 0 || n > kCapacity) return false;
        const uint64_t w = write_.load(std::memory_order_acquire);
        if (w < static_cast<uint64_t>(n)) return false;
        const uint64_t start = w - static_cast<uint64_t>(n);
        for (int i = 0; i < n; ++i) {
            dst[i] = ring_[(start + static_cast<uint64_t>(i)) & kMask].load(std::memory_order_relaxed);
        }
        // Pairs with the writer's release fence: any sample of a block stored after our window
        // makes that block's reservation visible here. Checking the published index alone missed
        // a block stored but not yet published.
        std::atomic_thread_fence(std::memory_order_acquire);
        const uint64_t reserved = reserve_.load(std::memory_order_relaxed);
        return reserved - start <= static_cast<uint64_t>(kCapacity);
    }

private:
    std::array<std::atomic<float>, kCapacity> ring_{};
    std::atomic<uint64_t> write_{0};
    std::atomic<uint64_t> reserve_{0};  // end of the block being written (>= write_)
    std::atomic<int> rate_{0};
    std::atomic<bool> enabled_{false};
};

class SpectrumAnalyzer {
public:
    static constexpr int kFftSize = 2048;
    /** Floor for silent or empty bands. */
    static constexpr float kFloorDb = -120.f;

    SpectrumAnalyzer() : window_(kFftSize), samples_(kFftSize), bins_(kFftSize), power_(kFftSize / 2 + 1) {
        double sum = 0.0;
        for (int i = 0; i < kFftSize; ++i) {
            const double w = 0.5 - 0.5 * std::cos(2.0 * kPi * i / (kFftSize - 1));
            window_[i] = static_cast<float>(w);
            sum += w;
        }
        // A full-scale sine centred on a bin reads 0 dBFS: |X| = A * sum(w) / 2.
        norm_ = static_cast<float>(2.0 / sum);
    }

    /**
     * Reader thread. Reads the newest window from [tap] and writes [bands] values in dBFS,
     * band i covering [minHz, maxHz] split log-evenly (the EQ plot's x axis). False (and [out]
     * untouched) while the tap has no complete window or no sample rate yet.
     */
    bool Analyze(const SpectrumTap& tap, float* out, int bands, float minHz, float maxHz) {
        const int rate = tap.SampleRate();
        if (out == nullptr || bands <= 0 || rate <= 0 || !(minHz > 0.f) || !(maxHz > minHz)) return false;
        if (!tap.Snapshot(samples_.data(), kFftSize)) return false;
        AnalyzeSamples(samples_.data(), rate, out, bands, minHz, maxHz);
        return true;
    }

    /** The FFT and band reduction on [kFftSize] given samples (also used by host tests). */
    void AnalyzeSamples(const float* in, int rate, float* out, int bands, float minHz, float maxHz) {
        for (int i = 0; i < kFftSize; ++i) bins_[i] = std::complex<float>(in[i] * window_[i], 0.f);
        Fft(bins_);
        const int half = kFftSize / 2;
        for (int k = 0; k <= half; ++k) {
            const float mag = std::abs(bins_[k]) * norm_;
            power_[k] = mag * mag;
        }
        const double binHz = static_cast<double>(rate) / kFftSize;
        const double ratio = std::log(static_cast<double>(maxHz) / minHz);
        for (int b = 0; b < bands; ++b) {
            const double lo = minHz * std::exp(ratio * b / bands);
            const double hi = minHz * std::exp(ratio * (b + 1) / bands);
            const double nyquist = rate * 0.5;
            if (lo >= nyquist) {
                out[b] = kFloorDb;
                continue;
            }
            int k0 = static_cast<int>(std::ceil(lo / binHz));
            int k1 = static_cast<int>(std::floor(std::min(hi, nyquist) / binHz));
            float p = 0.f;
            if (k1 < k0) {
                // Narrower than a bin (low frequencies): the bin holding the band centre.
                const int k = std::clamp(static_cast<int>(std::lround(std::sqrt(lo * hi) / binHz)), 0, half);
                p = power_[k];
            } else {
                k0 = std::clamp(k0, 0, half);
                k1 = std::clamp(k1, 0, half);
                for (int k = k0; k <= k1; ++k) p = std::max(p, power_[k]);
            }
            out[b] = p > 1e-12f ? std::max(kFloorDb, 10.f * std::log10(p)) : kFloorDb;
        }
    }

private:
    static constexpr double kPi = 3.14159265358979323846;

    /** In-place iterative radix-2 FFT (size kFftSize). Twiddles computed per stage; reader thread only. */
    static void Fft(std::vector<std::complex<float>>& a) {
        const int n = static_cast<int>(a.size());
        for (int i = 1, j = 0; i < n; ++i) {
            int bit = n >> 1;
            for (; j & bit; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) std::swap(a[i], a[j]);
        }
        for (int len = 2; len <= n; len <<= 1) {
            const double ang = -2.0 * kPi / len;
            const std::complex<double> wl(std::cos(ang), std::sin(ang));
            for (int i = 0; i < n; i += len) {
                std::complex<double> w(1.0, 0.0);
                for (int k = 0; k < len / 2; ++k) {
                    const std::complex<float> wf(static_cast<float>(w.real()), static_cast<float>(w.imag()));
                    const std::complex<float> u = a[i + k];
                    const std::complex<float> v = a[i + k + len / 2] * wf;
                    a[i + k] = u + v;
                    a[i + k + len / 2] = u - v;
                    w *= wl;
                }
            }
        }
    }

    std::vector<float> window_;
    std::vector<float> samples_;
    std::vector<std::complex<float>> bins_;
    std::vector<float> power_;
    float norm_ = 1.f;
};

}  // namespace trackforge
