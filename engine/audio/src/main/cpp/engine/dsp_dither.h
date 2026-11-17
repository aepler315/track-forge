#pragma once

#include <cmath>
#include <cstdint>

namespace trackforge {

/**
 * §8.1 TPDF dither for integer delivery (R8.6-07), seedable for the offline harness
 * (R21.3-01). One xorshift32 stream feeds both channels in interleaved order, so the
 * L and R noise are independent draws (uncorrelated, white).
 *
 * Realtime-safe: no allocation, no locks. All arithmetic is in double so the
 * triangular PDF survives at 24 bits even for loud samples (BN-200: at |x| ≥ 0.5 a
 * 24-bit LSB is only two float ulps, which collapsed the float-domain dither).
 */
class TpdfDither {
public:
    static constexpr uint32_t kDefaultSeed = 0xA341316Cu;

    void Seed(uint32_t seed) { state_ = seed != 0u ? seed : kDefaultSeed; }

    /** Uniform on (-0.5, 0.5), centred (24-bit resolution from the high bits). */
    double Uniform() {
        uint32_t x = state_;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        state_ = x;
        return (static_cast<double>(x >> 8) + 0.5) * (1.0 / 16777216.0) - 0.5;
    }

    /** Triangular on (-1, 1) LSB: the sum of two independent uniforms. */
    double NextLsb() { return Uniform() + Uniform(); }

    /**
     * Quantize [x] (full scale ±1) to the grid 1/[scale] with TPDF dither and
     * round-to-nearest, clamped to [-qLimit, qLimitHi] grid steps.
     */
    float Quantize(float x, double scale, double qLimitLo, double qLimitHi) {
        double q = std::floor(static_cast<double>(x) * scale + NextLsb() + 0.5);
        if (q < qLimitLo) q = qLimitLo;
        if (q > qLimitHi) q = qLimitHi;
        return static_cast<float>(q / scale);
    }

    /**
     * Grid limits for [bits] (16 or 24) under the safety-clip [ceiling] (linear):
     * |output| ≤ ceiling after dither (R21.3-04), and within the integer format.
     */
    static void Limits(int bits, float ceiling, double* scale, double* lo, double* hi) {
        const double s = bits == 24 ? 8388608.0 : 32768.0;
        double c = std::floor(static_cast<double>(ceiling) * s);
        if (c < 0.0) c = 0.0;
        *scale = s;
        *hi = c < s - 1.0 ? c : s - 1.0;
        *lo = -(c < s ? c : s);
    }

private:
    uint32_t state_ = kDefaultSeed;
};

}  // namespace trackforge
