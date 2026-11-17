#pragma once

#include <cmath>
#include <cstdint>

namespace trackforge {

/** Parametric band type (§12). */
enum class EqBandType : int {
    Peak = 0,
    LowShelf = 1,
    HighShelf = 2,
    LowPass = 3,
    HighPass = 4,
    Notch = 5,
    Bypass = 6,
};

struct EqBandParams {
    EqBandType type = EqBandType::Bypass;
    float freqHz = 1000.f;
    float gainDb = 0.f;   // ±18
    float q = 1.f;        // 0.1–10
    bool enabled = false;
};

/**
 * §12 [R12-02]: band centres are clamped to ≤ 0.45 × the engine rate the stream was configured
 * at (Design runs on every configure / rate reopen). Mirrored by the Kotlin curve port
 * (`EqResponse.ENGINE_CLAMP_RATIO`), which also drives the editor's clamp flag (BN-162).
 */
constexpr double kEqCentreClampRatio = 0.45;

/** Normalized (a0 = 1) biquad coefficients. Identity = {1, 0, 0, 0, 0}. */
struct BiquadCoeffs {
    double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;

    bool operator==(const BiquadCoeffs& o) const {
        return b0 == o.b0 && b1 == o.b1 && b2 == o.b2 && a1 == o.a1 && a2 == o.a2;
    }
    bool operator!=(const BiquadCoeffs& o) const { return !(*this == o); }

    /**
     * RBJ cookbook design (§12). Returns true when the band is an identity/bypass
     * (disabled, Bypass type, or a 0 dB peak), in which case [out] is identity.
     */
    static bool Design(const EqBandParams& p, double sampleRate, BiquadCoeffs* out) {
        *out = BiquadCoeffs{};
        if (!p.enabled || p.type == EqBandType::Bypass || sampleRate <= 0.0) return true;
        if (p.type == EqBandType::Peak && std::fabs(p.gainDb) <= 1e-6f) return true;
        const double fs = sampleRate;
        double f = static_cast<double>(p.freqHz);
        if (f < 10.0) f = 10.0;
        if (f > fs * kEqCentreClampRatio) f = fs * kEqCentreClampRatio;
        double Q = static_cast<double>(p.q);
        if (Q < 0.1) Q = 0.1;
        if (Q > 10.0) Q = 10.0;
        const double A = std::pow(10.0, static_cast<double>(p.gainDb) / 40.0);
        const double w0 = 2.0 * 3.14159265358979323846 * f / fs;
        const double cosw = std::cos(w0);
        const double sinw = std::sin(w0);
        const double alpha = sinw / (2.0 * Q);

        double b0 = 1, b1 = 0, b2 = 0, a0 = 1, a1 = 0, a2 = 0;
        switch (p.type) {
            case EqBandType::Peak:
                b0 = 1.0 + alpha * A;
                b1 = -2.0 * cosw;
                b2 = 1.0 - alpha * A;
                a0 = 1.0 + alpha / A;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha / A;
                break;
            case EqBandType::LowShelf: {
                const double k = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) - (A - 1.0) * cosw + k);
                b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosw);
                b2 = A * ((A + 1.0) - (A - 1.0) * cosw - k);
                a0 = (A + 1.0) + (A - 1.0) * cosw + k;
                a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosw);
                a2 = (A + 1.0) + (A - 1.0) * cosw - k;
                break;
            }
            case EqBandType::HighShelf: {
                const double k = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) + (A - 1.0) * cosw + k);
                b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosw);
                b2 = A * ((A + 1.0) + (A - 1.0) * cosw - k);
                a0 = (A + 1.0) - (A - 1.0) * cosw + k;
                a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosw);
                a2 = (A + 1.0) - (A - 1.0) * cosw - k;
                break;
            }
            case EqBandType::LowPass:
                b0 = (1.0 - cosw) * 0.5;
                b1 = 1.0 - cosw;
                b2 = (1.0 - cosw) * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha;
                break;
            case EqBandType::HighPass:
                b0 = (1.0 + cosw) * 0.5;
                b1 = -(1.0 + cosw);
                b2 = (1.0 + cosw) * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha;
                break;
            case EqBandType::Notch:
                b0 = 1.0;
                b1 = -2.0 * cosw;
                b2 = 1.0;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha;
                break;
            case EqBandType::Bypass:
            default:
                return true;
        }
        out->b0 = b0 / a0;
        out->b1 = b1 / a0;
        out->b2 = b2 / a0;
        out->a1 = a1 / a0;
        out->a2 = a2 / a0;
        return false;
    }
};

/**
 * Transposed direct-form II biquad (§12). Coefficients and state in float64.
 * Process is allocation-free.
 */
class Biquad {
public:
    void reset() { z1_ = z2_ = 0.0; }

    void setBypass() {
        c_ = BiquadCoeffs{};
        bypass_ = true;
    }

    void design(const EqBandParams& p, double sampleRate) {
        bypass_ = BiquadCoeffs::Design(p, sampleRate, &c_);
    }

    float process(float x) {
        if (bypass_) return x;
        const double y = c_.b0 * x + z1_;
        z1_ = c_.b1 * x - c_.a1 * y + z2_;
        z2_ = c_.b2 * x - c_.a2 * y;
        return static_cast<float>(y);
    }

    bool isBypass() const { return bypass_; }

private:
    BiquadCoeffs c_{};
    double z1_ = 0.0, z2_ = 0.0;
    bool bypass_ = true;
};

/**
 * Stereo TDF-II section whose coefficients ramp linearly to a new design
 * (§8.3 coefficient smoothing, 10–30 ms). Linear interpolation between two
 * stable designs stays inside the (a1, a2) stability triangle, which is convex.
 * Filter state is kept across coefficient changes; it is reset only on a
 * discontinuity (§8.10). A band that ramps to identity drains its two state
 * samples and then hard-bypasses (R8.1-06).
 */
class RampedStereoBiquad {
public:
    void reset() { zl1_ = zl2_ = zr1_ = zr2_ = 0.0; }

    /** Jump straight to [p] (stream open / first configure). Clears state. */
    void snapTo(const EqBandParams& p, double sampleRate) {
        targetIdentity_ = BiquadCoeffs::Design(p, sampleRate, &target_);
        cur_ = target_;
        remaining_ = 0;
        drain_ = 0;
        active_ = !targetIdentity_;
        reset();
    }

    /** Ramp to [p] over [samples] frames. No-op when the design is unchanged. */
    void setTarget(const EqBandParams& p, double sampleRate, int samples) {
        BiquadCoeffs next;
        const bool identity = BiquadCoeffs::Design(p, sampleRate, &next);
        if (next == target_) return;
        target_ = next;
        targetIdentity_ = identity;
        if (!active_) {
            if (identity) return;   // idle → idle
            cur_ = BiquadCoeffs{};  // ramp in from identity with clean state
            reset();
        }
        active_ = true;
        drain_ = 0;
        if (samples <= 1) {
            cur_ = target_;
            remaining_ = 0;
            if (identity) drain_ = 2;
            return;
        }
        const double inv = 1.0 / static_cast<double>(samples);
        step_.b0 = (target_.b0 - cur_.b0) * inv;
        step_.b1 = (target_.b1 - cur_.b1) * inv;
        step_.b2 = (target_.b2 - cur_.b2) * inv;
        step_.a1 = (target_.a1 - cur_.a1) * inv;
        step_.a2 = (target_.a2 - cur_.a2) * inv;
        remaining_ = samples;
    }

    /** True when the section is bypassed and settled (skip entirely). */
    bool idle() const { return !active_; }
    /** Coefficients the section is at or ramping to. */
    const BiquadCoeffs& target() const { return target_; }
    bool settled() const { return remaining_ == 0 && drain_ == 0; }

    void processFrame(float& L, float& R) {
        if (!active_) return;
        if (remaining_ > 0) {
            if (--remaining_ == 0) {
                cur_ = target_;
                if (targetIdentity_) drain_ = 2;
            } else {
                cur_.b0 += step_.b0;
                cur_.b1 += step_.b1;
                cur_.b2 += step_.b2;
                cur_.a1 += step_.a1;
                cur_.a2 += step_.a2;
            }
        } else if (drain_ > 0) {
            if (--drain_ == 0) {
                // Identity coefficients have flushed the two state samples.
                active_ = false;
                reset();
                return;
            }
        }
        const double xl = L;
        const double yl = cur_.b0 * xl + zl1_;
        zl1_ = cur_.b1 * xl - cur_.a1 * yl + zl2_;
        zl2_ = cur_.b2 * xl - cur_.a2 * yl;
        const double xr = R;
        const double yr = cur_.b0 * xr + zr1_;
        zr1_ = cur_.b1 * xr - cur_.a1 * yr + zr2_;
        zr2_ = cur_.b2 * xr - cur_.a2 * yr;
        L = static_cast<float>(yl);
        R = static_cast<float>(yr);
    }

    /** Mono path (channel 0 only). */
    void processMono(float& x) {
        float dummy = 0.f;
        processFrame(x, dummy);
    }

private:
    BiquadCoeffs cur_{}, target_{}, step_{};
    bool targetIdentity_ = true;
    bool active_ = false;
    int remaining_ = 0;
    int drain_ = 0;
    double zl1_ = 0.0, zl2_ = 0.0, zr1_ = 0.0, zr2_ = 0.0;
};

}  // namespace trackforge
