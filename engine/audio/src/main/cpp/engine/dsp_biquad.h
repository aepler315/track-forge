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
     * §12 [R12-03]/[R12-06] matched design (BN-230). Returns true when the band is an
     * identity/bypass (disabled, Bypass type, or a 0 dB peak), in which case [out] is identity.
     *
     * The analog prototypes are the RBJ cookbook ones (`AnalogMagSq`). Instead of the
     * bilinear transform, which squeezes the whole analog axis into 0..fs/2 and so bends
     * every band near Nyquist, the digital section is matched to the prototype:
     *  - poles: impulse-invariant (exact s-plane to z-plane pole mapping, Vicanek 2016);
     *  - numerator: matched in magnitude at DC, at the band's own frequency and at
     *    0.45 x fs, the top of the R12-06 range ("Nyquist-matched": the high-frequency gain
     *    is prescribed instead of being forced to the bilinear's value);
     *  - sharp zeros (zero Q >= 1, zero frequency below 0.40 x fs) blend smoothly into
     *    impulse-invariant zeros, which a 3-point magnitude match cannot place;
     *  - a cut peak, a cut low shelf and a boosting high shelf are designed as the inverse
     *    of their mirror image, so the impulse-invariant pair is always the lower or
     *    sharper one; LP has the 3-point numerator, HP a double zero at DC matched at f0,
     *    notch zeros on the unit circle at f0.
     * Every switch is continuous (smoothstep blends), so dragging a band never jumps. All
     * closed form, float64, no allocation: it runs at the callback's buffer boundary.
     * A design that is not strictly stable falls back to the bilinear RBJ section
     * (`DesignRbj`); the host sweep (dsp_correctness) checks that this never happens.
     * Mirrored line for line by `EqResponse.design` (Kotlin), pinned by shared vectors.
     */
    static bool Design(const EqBandParams& p, double sampleRate, BiquadCoeffs* out) {
        *out = BiquadCoeffs{};
        if (!p.enabled || p.type == EqBandType::Bypass || sampleRate <= 0.0) return true;
        if (p.type == EqBandType::Peak && std::fabs(p.gainDb) <= 1e-6f) return true;
        if (p.type < EqBandType::Peak || p.type > EqBandType::Notch) return true;
        const double fs = sampleRate;
        double f0 = static_cast<double>(p.freqHz);
        if (f0 < 10.0) f0 = 10.0;
        if (f0 > fs * kEqCentreClampRatio) f0 = fs * kEqCentreClampRatio;
        double q = static_cast<double>(p.q);
        if (q < 0.1) q = 0.1;
        if (q > 10.0) q = 10.0;
        const EqBandType t = p.type;
        const bool gained = t == EqBandType::Peak || t == EqBandType::LowShelf || t == EqBandType::HighShelf;
        double A = gained ? std::pow(10.0, static_cast<double>(p.gainDb) / 40.0) : 1.0;
        const bool inv = (t == EqBandType::Peak && A < 1.0) || (t == EqBandType::LowShelf && A < 1.0) ||
                         (t == EqBandType::HighShelf && A > 1.0);
        if (inv) A = 1.0 / A;
        const double sA = std::sqrt(A);
        double fp = f0, qp = q, fz = f0, qz = q;
        if (t == EqBandType::Peak) {
            qp = q * A;
            qz = q / A;
        } else if (t == EqBandType::LowShelf) {
            fp = f0 / sA;
            fz = f0 * sA;
        } else if (t == EqBandType::HighShelf) {
            fp = f0 * sA;
            fz = f0 / sA;
        }
        double a1 = 0.0, a2 = 0.0;
        ImpulseInvariant(fp, qp, fs, &a1, &a2);
        const double up = kEqCentreClampRatio * fs;
        // |H_analog|^2 x |A(e^jw)|^2: the squared magnitude the numerator must have.
        auto target = [&](double f) { return AnalogMagSq(t, f0, A, q, f) * PolyMagSq(a1, a2, kTwoPi * f / fs); };
        double b0 = 1.0, b1 = 0.0, b2 = 0.0;
        if (t == EqBandType::HighPass) {
            const double s = std::sin(0.5 * kTwoPi * f0 / fs);
            const double g = std::sqrt(target(f0)) / (4.0 * s * s);
            b0 = g;
            b1 = -2.0 * g;
            b2 = g;
        } else if (t == EqBandType::Notch) {
            const double c = std::cos(kTwoPi * f0 / fs);
            const double gd = (1.0 + a1 + a2) / (2.0 - 2.0 * c);
            const double gn = std::sqrt(AnalogMagSq(t, f0, A, q, 0.5 * fs)) * (1.0 - a1 + a2) / (2.0 + 2.0 * c);
            const double mu = 0.5 * Smoothstep(0.125 * fs, kEqCentreClampRatio * fs, f0);
            const double g = std::pow(gd, 1.0 - mu) * std::pow(gn, mu);
            b0 = g;
            b1 = -2.0 * g * c;
            b2 = g;
        } else {
            const double h0 = t == EqBandType::LowShelf ? A * A : 1.0;
            const double dc = 1.0 + a1 + a2;
            const double B0 = h0 * h0 * dc * dc;
            const double ft = (t == EqBandType::Peak || t == EqBandType::LowPass) ? f0 : fz;
            const double half = 0.5 * up;
            const double fm = ft <= half ? ft : half + 0.3 * up * std::tanh((ft - half) / (0.3 * up));
            double P0, P1, P2, U0, U1, U2;
            Phis(kTwoPi * fm / fs, &P0, &P1, &P2);
            Phis(kTwoPi * up / fs, &U0, &U1, &U2);
            const double r1 = target(fm) - B0 * P0;
            const double r2 = target(up) - B0 * U0;
            const double det = P1 * U2 - P2 * U1;
            double B1 = (r1 * U2 - P2 * r2) / det;
            double B2 = (P1 * r2 - r1 * U1) / det;
            if (t != EqBandType::LowPass) {
                const double lam = Smoothstep(1.0, 3.0, qz) * (1.0 - Smoothstep(0.30 * fs, 0.40 * fs, fz));
                if (lam > 0.0) {
                    double c1 = 0.0, c2 = 0.0;
                    ImpulseInvariant(fz, qz, fs, &c1, &c2);
                    const double zdc = 1.0 + c1 + c2;
                    const double g2 = B0 / (zdc * zdc);
                    const double zny = 1.0 - c1 + c2;
                    B1 = (1.0 - lam) * B1 + lam * g2 * zny * zny;
                    B2 = (1.0 - lam) * B2 + lam * (-4.0 * g2 * c2);
                }
            }
            const double floorNy = 0.25 * target(0.5 * fs);
            if (B1 < floorNy) B1 = floorNy;
            if (!Factor(B0, B1, B2, &b0, &b1, &b2)) return DesignRbj(p, sampleRate, out);
        }
        BiquadCoeffs c;
        if (inv) {
            c.b0 = 1.0 / b0;
            c.b1 = a1 / b0;
            c.b2 = a2 / b0;
            c.a1 = b1 / b0;
            c.a2 = b2 / b0;
        } else {
            c.b0 = b0;
            c.b1 = b1;
            c.b2 = b2;
            c.a1 = a1;
            c.a2 = a2;
        }
        if (!IsStable(c)) return DesignRbj(p, sampleRate, out);
        *out = c;
        return false;
    }

    /** Strictly inside the (a1, a2) stability triangle, all coefficients finite. */
    static bool IsStable(const BiquadCoeffs& c) {
        if (!std::isfinite(c.b0) || !std::isfinite(c.b1) || !std::isfinite(c.b2) || !std::isfinite(c.a1) ||
            !std::isfinite(c.a2)) {
            return false;
        }
        return std::fabs(c.a2) < 1.0 && std::fabs(c.a1) < 1.0 + c.a2;
    }

    /**
     * |H(jW)|^2 of the §12 RBJ analog prototypes at [hz] (centre [f0], amplitude [A] =
     * 10^(dB/40), [q]). A low shelf's DC gain and a high shelf's top gain are A^2.
     */
    static double AnalogMagSq(EqBandType t, double f0, double A, double q, double hz) {
        const double x = hz / f0, x2 = x * x;
        const double sA = std::sqrt(A);
        auto m = [&](double c2, double c1, double c0) {  // |c2 s^2 + c1 s + c0|^2 at s = jx
            const double re = c0 - c2 * x2, im = c1 * x;
            return re * re + im * im;
        };
        switch (t) {
            case EqBandType::Peak: return m(1.0, A / q, 1.0) / m(1.0, 1.0 / (A * q), 1.0);
            case EqBandType::LowShelf: return A * A * m(1.0, sA / q, A) / m(A, sA / q, 1.0);
            case EqBandType::HighShelf: return A * A * m(A, sA / q, 1.0) / m(1.0, sA / q, A);
            case EqBandType::LowPass: return 1.0 / m(1.0, 1.0 / q, 1.0);
            case EqBandType::HighPass: return x2 * x2 / m(1.0, 1.0 / q, 1.0);
            case EqBandType::Notch: return m(1.0, 0.0, 1.0) / m(1.0, 1.0 / q, 1.0);
            default: return 1.0;
        }
    }

    /**
     * Plain prewarped-bilinear RBJ cookbook section: the pre-BN-230 design, kept as the
     * never-expected fallback of `Design` and as the "independent RBJ evaluation" of R21.3-13.
     */
    static bool DesignRbj(const EqBandParams& p, double sampleRate, BiquadCoeffs* out) {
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
        const double w0 = kTwoPi * f / fs;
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

private:
    static constexpr double kTwoPi = 2.0 * 3.14159265358979323846;

    /** Impulse-invariant map of s^2 + s*Wn/Q + Wn^2 (Wn = 2*pi*[fn]) to 1 + c1 z^-1 + c2 z^-2. */
    static void ImpulseInvariant(double fn, double Q, double fs, double* c1, double* c2) {
        const double w = kTwoPi * fn / fs;
        const double z = 1.0 / (2.0 * Q);
        const double e = std::exp(-z * w);
        if (z < 1.0) *c1 = -2.0 * e * std::cos(std::sqrt(1.0 - z * z) * w);
        else *c1 = -2.0 * e * std::cosh(std::sqrt(z * z - 1.0) * w);
        *c2 = e * e;
    }

    /** phi0 = cos^2(w/2), phi1 = sin^2(w/2), phi2 = 4*phi0*phi1 (Vicanek's basis for |.|^2 on the unit circle). */
    static void Phis(double w, double* p0, double* p1, double* p2) {
        const double s = std::sin(0.5 * w);
        *p1 = s * s;
        *p0 = 1.0 - *p1;
        *p2 = 4.0 * *p0 * *p1;
    }

    /** |1 + c1 e^-jw + c2 e^-2jw|^2 in the phi basis. */
    static double PolyMagSq(double c1, double c2, double w) {
        double p0, p1, p2;
        Phis(w, &p0, &p1, &p2);
        const double d = 1.0 + c1 + c2, n = 1.0 - c1 + c2;
        return d * d * p0 + n * n * p1 - 4.0 * c2 * p2;
    }

    static double Smoothstep(double e0, double e1, double x) {
        double t = (x - e0) / (e1 - e0);
        if (t < 0.0) t = 0.0;
        if (t > 1.0) t = 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * Minimum-phase b0 + b1 z^-1 + b2 z^-2 whose squared magnitude is
     * P0*phi0 + P1*phi1 + P2*phi2 (Vicanek). When the three values admit no real factor the
     * zeros go onto the unit circle (b0 = b2), keeping the DC and Nyquist magnitudes.
     */
    static bool Factor(double P0, double P1, double P2, double* b0, double* b1, double* b2) {
        const double s0 = std::sqrt(P0 > 0.0 ? P0 : 0.0);
        const double s1 = std::sqrt(P1 > 0.0 ? P1 : 0.0);
        const double W = 0.5 * (s0 + s1);
        if (!(W > 0.0)) return false;
        const double d = W * W + P2;
        *b1 = 0.5 * (s0 - s1);
        if (d < 0.0) {
            *b0 = 0.5 * W;
            *b2 = 0.5 * W;
            return true;
        }
        *b0 = 0.5 * (W + std::sqrt(d));
        *b2 = -P2 / (4.0 * *b0);
        return true;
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
