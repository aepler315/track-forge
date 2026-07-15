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
 * Transposed direct-form II biquad (§12). Coefficients computed in float64;
 * state is float32 for the RT path. Process is allocation-free.
 */
class Biquad {
public:
    void reset() {
        z1_ = z2_ = 0.0;
    }

    void setBypass() {
        b0_ = 1.0;
        b1_ = b2_ = a1_ = a2_ = 0.0;
        bypass_ = true;
    }

    void design(const EqBandParams& p, double sampleRate) {
        if (!p.enabled || p.type == EqBandType::Bypass || sampleRate <= 0.0) {
            setBypass();
            return;
        }
        bypass_ = false;
        const double fs = sampleRate;
        double f = static_cast<double>(p.freqHz);
        if (f < 10.0) f = 10.0;
        if (f > fs * 0.49) f = fs * 0.49;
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
            case EqBandType::Peak: {
                b0 = 1.0 + alpha * A;
                b1 = -2.0 * cosw;
                b2 = 1.0 - alpha * A;
                a0 = 1.0 + alpha / A;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha / A;
                break;
            }
            case EqBandType::LowShelf: {
                const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) - (A - 1.0) * cosw + twoSqrtAAlpha);
                b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * cosw);
                b2 = A * ((A + 1.0) - (A - 1.0) * cosw - twoSqrtAAlpha);
                a0 = (A + 1.0) + (A - 1.0) * cosw + twoSqrtAAlpha;
                a1 = -2.0 * ((A - 1.0) + (A + 1.0) * cosw);
                a2 = (A + 1.0) + (A - 1.0) * cosw - twoSqrtAAlpha;
                break;
            }
            case EqBandType::HighShelf: {
                const double twoSqrtAAlpha = 2.0 * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0) + (A - 1.0) * cosw + twoSqrtAAlpha);
                b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * cosw);
                b2 = A * ((A + 1.0) + (A - 1.0) * cosw - twoSqrtAAlpha);
                a0 = (A + 1.0) - (A - 1.0) * cosw + twoSqrtAAlpha;
                a1 = 2.0 * ((A - 1.0) - (A + 1.0) * cosw);
                a2 = (A + 1.0) - (A - 1.0) * cosw - twoSqrtAAlpha;
                break;
            }
            case EqBandType::LowPass: {
                b0 = (1.0 - cosw) * 0.5;
                b1 = 1.0 - cosw;
                b2 = (1.0 - cosw) * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha;
                break;
            }
            case EqBandType::HighPass: {
                b0 = (1.0 + cosw) * 0.5;
                b1 = -(1.0 + cosw);
                b2 = (1.0 + cosw) * 0.5;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha;
                break;
            }
            case EqBandType::Notch: {
                b0 = 1.0;
                b1 = -2.0 * cosw;
                b2 = 1.0;
                a0 = 1.0 + alpha;
                a1 = -2.0 * cosw;
                a2 = 1.0 - alpha;
                break;
            }
            case EqBandType::Bypass:
            default:
                setBypass();
                return;
        }

        b0_ = b0 / a0;
        b1_ = b1 / a0;
        b2_ = b2 / a0;
        a1_ = a1 / a0;
        a2_ = a2 / a0;
    }

    float process(float x) {
        if (bypass_) return x;
        // TDF-II
        const double y = b0_ * x + z1_;
        z1_ = b1_ * x - a1_ * y + z2_;
        z2_ = b2_ * x - a2_ * y;
        return static_cast<float>(y);
    }

    bool isBypass() const { return bypass_; }

private:
    double b0_ = 1.0, b1_ = 0.0, b2_ = 0.0, a1_ = 0.0, a2_ = 0.0;
    double z1_ = 0.0, z2_ = 0.0;
    bool bypass_ = true;
};

}  // namespace trackforge
