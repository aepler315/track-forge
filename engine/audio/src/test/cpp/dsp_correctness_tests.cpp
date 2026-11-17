// §21.3 [R21.3-04] DSP correctness on the real bus (offline, R21.3-01):
//  - EQ magnitude: stepped sines through DspBus at 44.1/48/96 kHz, measured by a
//    least-squares projection over whole cycles, against an independent analytic
//    evaluation of the §12 [R12-01]/[R12-02] RBJ biquads: within ±0.1 dB.
//  - TPDF dither: generator PDF/whiteness, total-error statistics on the bus at 16 and
//    24 bits (mean 0, variance LSB²/4 for every input offset and amplitude), noise
//    floor, uncorrelated L/R, seedable (R21.3-01), only for 16/24-bit integer delivery
//    (R8.6-07), dither off bit-transparent, sample peak ≤ ceiling after dither.
//  - Zipper-free parameter changes outside the reverb (§8.3), balance law (R8.1-05).
// Deterministic, single-threaded.
#include "dsp_bus.h"
#include "dsp_dither.h"
#include "output_policy.h"

#include <algorithm>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstdio>
#include <vector>

using namespace trackforge;

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)
#define CHECK_NEAR(a, b, eps) do { const double va = (a), vb = (b); if (std::fabs(va - vb) > (eps)) { std::fprintf(stderr, "FAIL %s:%d: %s=%.9g vs %s=%.9g (tol %g)\n", __FILE__, __LINE__, #a, va, #b, vb, static_cast<double>(eps)); ++failures; } } while (0)

constexpr double kPi = 3.14159265358979323846;
constexpr int kBlock = 256;

DspParams Plain(int rate) {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    p.sampleRate = rate;
    return p;
}

/** Bus at [rate]: SetSampleRate first, because ApplyPending keeps the bus's own rate. */
void Setup(DspBus& bus, const DspParams& p, int rate) {
    bus.SetSampleRate(rate);
    bus.Configure(p);
    bus.SourceFramesFor(0);
}

void RunBlocks(DspBus& bus, const float* in, float* out, int frames) {
    for (int off = 0; off < frames; off += kBlock) {
        const int n = std::min(kBlock, frames - off);
        CHECK(bus.SourceFramesFor(n) == n);
        bus.Process(in + static_cast<size_t>(off) * 2u, n, out + static_cast<size_t>(off) * 2u, n, 2);
    }
}

// ---------------------------------------------------------------------------
// Independent analytic reference: RBJ cookbook (§12), evaluated as |H(e^jw)|.
// Written separately from dsp_biquad.h so a design slip shows up here.
// ---------------------------------------------------------------------------

struct Ref {
    double b0, b1, b2, a0, a1, a2;
    bool identity;
};

Ref RefDesign(const EqBandParams& p, double fs) {
    Ref r{1, 0, 0, 1, 0, 0, true};
    if (!p.enabled || p.type == EqBandType::Bypass) return r;
    if (p.type == EqBandType::Peak && p.gainDb == 0.f) return r;
    // R12-01 ranges / R12-02 centre clamp at 0.45 × the engine rate.
    const double f = std::min(std::max(static_cast<double>(p.freqHz), 10.0), 0.45 * fs);
    const double q = std::min(std::max(static_cast<double>(p.q), 0.1), 10.0);
    const double A = std::pow(10.0, p.gainDb / 40.0);
    const double w = 2 * kPi * f / fs, c = std::cos(w), al = std::sin(w) / (2 * q);
    const double sA = std::sqrt(A);
    r.identity = false;
    switch (p.type) {
        case EqBandType::Peak: r = {1 + al * A, -2 * c, 1 - al * A, 1 + al / A, -2 * c, 1 - al / A, false}; break;
        case EqBandType::LowShelf:
            r = {A * ((A + 1) - (A - 1) * c + 2 * sA * al), 2 * A * ((A - 1) - (A + 1) * c),
                 A * ((A + 1) - (A - 1) * c - 2 * sA * al), (A + 1) + (A - 1) * c + 2 * sA * al,
                 -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - 2 * sA * al, false};
            break;
        case EqBandType::HighShelf:
            r = {A * ((A + 1) + (A - 1) * c + 2 * sA * al), -2 * A * ((A - 1) + (A + 1) * c),
                 A * ((A + 1) + (A - 1) * c - 2 * sA * al), (A + 1) - (A - 1) * c + 2 * sA * al,
                 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - 2 * sA * al, false};
            break;
        case EqBandType::LowPass: r = {(1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al, false}; break;
        case EqBandType::HighPass: r = {(1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al, false}; break;
        case EqBandType::Notch: r = {1, -2 * c, 1, 1 + al, -2 * c, 1 - al, false}; break;
        default: break;
    }
    return r;
}

double RefMag(const Ref& r, double hz, double fs) {
    if (r.identity) return 1.0;
    const std::complex<double> z1 = std::polar(1.0, -2 * kPi * hz / fs);
    const std::complex<double> z2 = z1 * z1;
    return std::abs((r.b0 + r.b1 * z1 + r.b2 * z2) / (r.a0 + r.a1 * z1 + r.a2 * z2));
}

/** Analog prototype |H(jΩ)| (R12-06), for the BN-201 deviation report only. */
double AnalogMag(const EqBandParams& p, double hz, double fs) {
    if (!p.enabled || p.type == EqBandType::Bypass) return 1.0;
    const double f0 = std::min(std::max(static_cast<double>(p.freqHz), 10.0), 0.45 * fs);
    const double q = std::min(std::max(static_cast<double>(p.q), 0.1), 10.0);
    const double A = std::pow(10.0, p.gainDb / 40.0), sA = std::sqrt(A);
    const std::complex<double> s(0.0, hz / f0);
    const std::complex<double> s2 = s * s;
    std::complex<double> h(1.0, 0.0);
    switch (p.type) {
        case EqBandType::Peak: h = (s2 + s * (A / q) + 1.0) / (s2 + s / (A * q) + 1.0); break;
        case EqBandType::LowShelf: h = A * (s2 + s * (sA / q) + A) / (A * s2 + s * (sA / q) + 1.0); break;
        case EqBandType::HighShelf: h = A * (A * s2 + s * (sA / q) + 1.0) / (s2 + s * (sA / q) + A); break;
        case EqBandType::LowPass: h = 1.0 / (s2 + s / q + 1.0); break;
        case EqBandType::HighPass: h = s2 / (s2 + s / q + 1.0); break;
        case EqBandType::Notch: h = (s2 + 1.0) / (s2 + s / q + 1.0); break;
        default: break;
    }
    return std::abs(h);
}

/** Slowest pole radius of a reference section (sets the settle time). */
double PoleRadius(const Ref& r) {
    if (r.identity) return 0.0;
    const double a1 = r.a1 / r.a0, a2 = r.a2 / r.a0;
    const double disc = a1 * a1 - 4 * a2;
    if (disc < 0) return std::sqrt(a2);
    const double sq = std::sqrt(disc);
    return std::max(std::fabs((-a1 + sq) / 2), std::fabs((-a1 - sq) / 2));
}

struct EqCase {
    const char* name;
    std::vector<EqBandParams> bands;
    float preampDb;
};

double Db(double lin) { return 20.0 * std::log10(lin); }

/**
 * Measures the bus EQ at stepped sine frequencies and compares with the reference.
 * Returns the worst |error| in dB over frequencies whose reference level is above
 * −60 dB (deeper stopband points are below what a 0.1 dB claim can mean in float).
 */
double MeasureEqCase(const EqCase& c, int rate, double* worstAnalogDb, double* atHz) {
    DspParams p = Plain(rate);
    p.eqEnabled = true;
    p.eqPreampDb = c.preampDb;
    p.eqBandCount = static_cast<int>(c.bands.size());
    for (size_t i = 0; i < c.bands.size(); ++i) p.eqBands[i] = c.bands[i];
    DspBus bus;
    Setup(bus, p, rate);

    std::vector<Ref> refs;
    double radius = 0.0;
    for (const auto& b : c.bands) {
        refs.push_back(RefDesign(b, rate));
        radius = std::max(radius, PoleRadius(refs.back()));
    }
    // Transient below 1e-8 of the step, plus the 20 ms coefficient/preamp ramp.
    int settle = 2 * static_cast<int>(0.02 * rate) + 64;
    if (radius > 0.0) settle += static_cast<int>(std::ceil(std::log(1e-8) / std::log(radius)));

    const int window = rate / 10;  // 0.1 s: f = k × 10 Hz fits whole cycles exactly
    const double fsd = static_cast<double>(rate);
    const double preamp = std::pow(10.0, c.preampDb / 20.0);
    const double amp = 0.05;
    std::vector<int> ks;
    for (double hz = 20.0; hz <= 0.45 * fsd; hz *= 1.25) ks.push_back(static_cast<int>(std::lround(hz / 10.0)));
    ks.push_back(static_cast<int>(0.45 * fsd / 10.0));
    for (const auto& b : c.bands) {
        const double f = std::min(std::max(static_cast<double>(b.freqHz), 10.0), 0.45 * fsd);
        ks.push_back(std::max(1, static_cast<int>(std::lround(f / 10.0))));  // nearest the centre
    }
    std::sort(ks.begin(), ks.end());
    ks.erase(std::unique(ks.begin(), ks.end()), ks.end());

    double worst = 0.0;
    *worstAnalogDb = 0.0;
    *atHz = 0.0;
    const int frames = settle + window;
    std::vector<float> in(static_cast<size_t>(frames) * 2u), out(in.size());
    for (int k : ks) {
        const double hz = 10.0 * k;
        double ref = preamp;
        double analog = preamp;
        for (size_t i = 0; i < refs.size(); ++i) {
            ref *= RefMag(refs[i], hz, fsd);
            analog *= AnalogMag(c.bands[i], hz, fsd);
        }
        if (Db(ref) < -60.0) continue;
        for (int n = 0; n < frames; ++n) {
            const float s = static_cast<float>(amp * std::sin(2 * kPi * hz * n / fsd));
            in[static_cast<size_t>(n) * 2] = s;
            in[static_cast<size_t>(n) * 2 + 1] = s;
        }
        bus.RequestStop();  // §8.10 Stop: EQ state cleared, coefficients snap to target
        RunBlocks(bus, in.data(), out.data(), frames);
        double sl = 0, cl = 0, sr = 0, cr = 0;
        for (int n = settle; n < frames; ++n) {
            const double ph = 2 * kPi * hz * n / fsd;
            sl += out[static_cast<size_t>(n) * 2] * std::sin(ph);
            cl += out[static_cast<size_t>(n) * 2] * std::cos(ph);
            sr += out[static_cast<size_t>(n) * 2 + 1] * std::sin(ph);
            cr += out[static_cast<size_t>(n) * 2 + 1] * std::cos(ph);
        }
        const double magL = 2.0 * std::hypot(sl, cl) / window / amp;
        const double magR = 2.0 * std::hypot(sr, cr) / window / amp;
        const double err = std::max(std::fabs(Db(magL) - Db(ref)), std::fabs(Db(magR) - Db(ref)));
        if (err > 0.1) {
            std::fprintf(stderr, "  %s @%d Hz rate %d: measured %.4f dB, analytic %.4f dB\n", c.name,
                         static_cast<int>(hz), rate, Db(magL), Db(ref));
        }
        if (err > worst) worst = err;
        const double adev = std::fabs(Db(magL) - Db(analog));
        if (adev > *worstAnalogDb) { *worstAnalogDb = adev; *atHz = hz; }
    }
    return worst;
}

EqBandParams Band(EqBandType t, float hz, float db, float q) { return EqBandParams{t, hz, db, q, true}; }

void TestEqMagnitudeMatchesAnalyticBiquad() {
    const std::vector<EqCase> cases = {
        {"peak 1k +12 Q1.41", {Band(EqBandType::Peak, 1000.f, 12.f, 1.41f)}, 0.f},
        {"peak 63 -18 Q4", {Band(EqBandType::Peak, 63.f, -18.f, 4.f)}, 0.f},
        {"peak 12k +18 Q0.7", {Band(EqBandType::Peak, 12000.f, 18.f, 0.7f)}, 0.f},
        {"peak 20 +6 Q10", {Band(EqBandType::Peak, 20.f, 6.f, 10.f)}, 0.f},
        {"peak 24k clamped +9 Q2", {Band(EqBandType::Peak, 24000.f, 9.f, 2.f)}, 0.f},
        {"lowshelf 100 +9 Q0.707", {Band(EqBandType::LowShelf, 100.f, 9.f, 0.707f)}, 0.f},
        {"highshelf 8k -12 Q0.707", {Band(EqBandType::HighShelf, 8000.f, -12.f, 0.707f)}, 0.f},
        {"highshelf 3k +6 Q2", {Band(EqBandType::HighShelf, 3000.f, 6.f, 2.f)}, 0.f},
        {"lowpass 2k Q0.707", {Band(EqBandType::LowPass, 2000.f, 0.f, 0.707f)}, 0.f},
        {"lowpass 18k Q2", {Band(EqBandType::LowPass, 18000.f, 0.f, 2.f)}, 0.f},
        {"highpass 40 Q0.5", {Band(EqBandType::HighPass, 40.f, 0.f, 0.5f)}, 0.f},
        {"highpass 5k Q1.2", {Band(EqBandType::HighPass, 5000.f, 0.f, 1.2f)}, 0.f},
        {"notch 3k Q5", {Band(EqBandType::Notch, 3000.f, 0.f, 5.f)}, 0.f},
        // A full 16-band preset (every type, stacked) with a negative preamp.
        {"16-band preset, preamp -6",
         {Band(EqBandType::HighPass, 25.f, 0.f, 0.707f), Band(EqBandType::LowShelf, 90.f, 6.f, 0.8f),
          Band(EqBandType::Peak, 160.f, -3.f, 1.2f), Band(EqBandType::Peak, 250.f, 2.f, 1.f),
          Band(EqBandType::Peak, 400.f, -4.f, 2.f), Band(EqBandType::Peak, 630.f, 1.5f, 1.4f),
          Band(EqBandType::Peak, 1000.f, -2.f, 1.f), Band(EqBandType::Peak, 1600.f, 3.f, 3.f),
          Band(EqBandType::Notch, 2200.f, 0.f, 8.f), Band(EqBandType::Peak, 3150.f, -5.f, 0.9f),
          Band(EqBandType::Peak, 4000.f, 4.f, 2.5f), Band(EqBandType::Peak, 6300.f, -1.f, 1.f),
          Band(EqBandType::HighShelf, 8000.f, 3.f, 0.7f), Band(EqBandType::Peak, 10000.f, -6.f, 4.f),
          Band(EqBandType::Peak, 12500.f, 2.f, 1.f), Band(EqBandType::LowPass, 19000.f, 0.f, 0.707f)},
         -6.f},
        // AutoEq-shaped preset with a positive preamp (R12-01 allows up to +6 dB).
        {"autoeq-like preset, preamp +3",
         {Band(EqBandType::LowShelf, 105.f, 5.5f, 0.71f), Band(EqBandType::Peak, 230.f, -1.8f, 0.5f),
          Band(EqBandType::Peak, 1800.f, 2.4f, 2.1f), Band(EqBandType::Peak, 3400.f, -3.9f, 3.f),
          Band(EqBandType::Peak, 5600.f, 1.3f, 4.5f), Band(EqBandType::HighShelf, 10000.f, -2.5f, 0.71f)},
         3.f},
    };
    for (int rate : {44100, 48000, 96000}) {
        for (const auto& c : cases) {
            double analog = 0.0, analogHz = 0.0;
            const double worst = MeasureEqCase(c, rate, &analog, &analogHz);
            std::printf("eq %-32s @%5d: max |bus - analytic| = %.5f dB; |bus - analog proto| = %.3f dB at %.0f Hz\n",
                        c.name, rate, worst, analog, analogHz);
            CHECK(worst <= 0.1);
        }
    }
}

/** Design-independent anchors of the RBJ shapes, checked on the reference itself. */
void TestEqReferenceAnchors() {
    const double fs = 48000.0;
    // Peak at f0 equals the gain.
    CHECK_NEAR(Db(RefMag(RefDesign(Band(EqBandType::Peak, 1000.f, 12.f, 1.41f), fs), 1000.0, fs)), 12.0, 1e-9);
    // Shelves: full gain at one end, 0 dB at the other.
    const Ref ls = RefDesign(Band(EqBandType::LowShelf, 100.f, 9.f, 0.707f), fs);
    CHECK_NEAR(Db(RefMag(ls, 0.0, fs)), 9.0, 1e-9);
    CHECK_NEAR(Db(RefMag(ls, fs / 2, fs)), 0.0, 1e-9);
    const Ref hs = RefDesign(Band(EqBandType::HighShelf, 8000.f, -12.f, 0.707f), fs);
    CHECK_NEAR(Db(RefMag(hs, 0.0, fs)), 0.0, 1e-9);
    CHECK_NEAR(Db(RefMag(hs, fs / 2, fs)), -12.0, 1e-9);
    // RBJ LP/HP at f0 = 20·log10(Q).
    CHECK_NEAR(Db(RefMag(RefDesign(Band(EqBandType::LowPass, 2000.f, 0.f, 2.f), fs), 2000.0, fs)), Db(2.0), 1e-9);
    CHECK_NEAR(Db(RefMag(RefDesign(Band(EqBandType::HighPass, 500.f, 0.f, 0.5f), fs), 500.0, fs)), Db(0.5), 1e-9);
    // And the engine's own design agrees coefficient for coefficient.
    for (const auto& b : {Band(EqBandType::Peak, 1000.f, 12.f, 1.41f), Band(EqBandType::HighShelf, 8000.f, -12.f, 0.707f),
                          Band(EqBandType::LowPass, 30000.f, 0.f, 0.707f)}) {
        BiquadCoeffs c;
        BiquadCoeffs::Design(b, fs, &c);
        const Ref r = RefDesign(b, fs);
        CHECK_NEAR(c.b0, r.b0 / r.a0, 1e-12);
        CHECK_NEAR(c.b1, r.b1 / r.a0, 1e-12);
        CHECK_NEAR(c.a2, r.a2 / r.a0, 1e-12);
    }
}

// ---------------------------------------------------------------------------
// TPDF dither
// ---------------------------------------------------------------------------

void TestDitherGeneratorIsTriangularAndWhite() {
    TpdfDither d;
    d.Seed(12345u);
    const int n = 1 << 20;
    std::vector<double> v(n);
    double sum = 0, sum2 = 0, lo = 0, hi = 0;
    for (int i = 0; i < n; ++i) {
        v[i] = d.NextLsb();
        sum += v[i];
        sum2 += v[i] * v[i];
        lo = std::min(lo, v[i]);
        hi = std::max(hi, v[i]);
    }
    const double mean = sum / n, var = sum2 / n - mean * mean;
    std::printf("tpdf generator: mean=%.5f var=%.5f (1/6=%.5f) range=[%.4f, %.4f]\n", mean, var, 1.0 / 6, lo, hi);
    CHECK(lo > -1.0 && hi < 1.0);   // ±1 LSB peak
    CHECK(lo < -0.99 && hi > 0.99); // and it reaches the extremes
    CHECK(std::fabs(mean) < 0.003);
    CHECK_NEAR(var, 1.0 / 6.0, 0.002);
    // Triangular histogram: 20 bins on (−1, 1), each within 5σ of the expected count.
    const int bins = 20;
    std::vector<int> hist(bins, 0);
    for (double x : v) hist[std::min(bins - 1, static_cast<int>((x + 1.0) * bins / 2.0))]++;
    auto cdf = [](double x) { return x < 0 ? 0.5 * (1 + x) * (1 + x) : 1 - 0.5 * (1 - x) * (1 - x); };
    for (int b = 0; b < bins; ++b) {
        const double a = -1.0 + 2.0 * b / bins, e = -1.0 + 2.0 * (b + 1) / bins;
        const double expected = n * (cdf(e) - cdf(a));
        CHECK(std::fabs(hist[b] - expected) < 5.0 * std::sqrt(expected) + 1.0);
    }
    // White: normalized autocorrelation at lags 1..16 ≈ 0 (1/√n ≈ 0.001).
    for (int lag = 1; lag <= 16; ++lag) {
        double acc = 0;
        for (int i = lag; i < n; ++i) acc += (v[i] - mean) * (v[i - lag] - mean);
        CHECK(std::fabs(acc / (n - lag) / var) < 0.006);
    }
    // Seeded: same seed, same stream; another seed, another stream (R21.3-01).
    TpdfDither a, b, c;
    a.Seed(7u); b.Seed(7u); c.Seed(8u);
    bool same = true, differ = false;
    for (int i = 0; i < 1000; ++i) {
        const double x = a.NextLsb();
        same = same && x == b.NextLsb();
        differ = differ || x != c.NextLsb();
    }
    CHECK(same);
    CHECK(differ);
}

/** Small radix-2 FFT for the spectrum check (test-only, not realtime). */
void Fft(std::vector<std::complex<double>>& a) {
    const size_t n = a.size();
    for (size_t i = 1, j = 0; i < n; ++i) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) std::swap(a[i], a[j]);
    }
    for (size_t len = 2; len <= n; len <<= 1) {
        const std::complex<double> wl = std::polar(1.0, -2 * kPi / static_cast<double>(len));
        for (size_t i = 0; i < n; i += len) {
            std::complex<double> w(1.0, 0.0);
            for (size_t k = 0; k < len / 2; ++k) {
                const auto u = a[i + k], t = a[i + k + len / 2] * w;
                a[i + k] = u + t;
                a[i + k + len / 2] = u - t;
                w *= wl;
            }
        }
    }
}

/** Renders a dithered bus: everything identity except TPDF dither at [bits]. */
std::vector<float> RenderDithered(const std::vector<float>& in, int bits, uint32_t seed, int rate = 48000) {
    DspBus bus;
    DspParams p = Plain(rate);
    p.ditherOn = true;
    p.outputBitDepth = bits;
    bus.SetDeliveredIntegerBits(bits);
    bus.SeedDither(seed);
    Setup(bus, p, rate);
    std::vector<float> out(in.size());
    RunBlocks(bus, in.data(), out.data(), static_cast<int>(in.size() / 2));
    return out;
}

/**
 * Total requantization error (dither + rounding) in LSB: TPDF makes its mean 0 and
 * its variance LSB²/4 independent of the input, for any offset between grid points
 * and at any amplitude (the discriminating test for a float-precision collapse).
 */
void TestDitherErrorIsSignalIndependent() {
    for (int bits : {16, 24}) {
        const double scale = bits == 24 ? 8388608.0 : 32768.0;
        for (double base : {0.0, 0.25, -0.5, 0.9}) {
            for (int k = 0; k < 8; ++k) {
                const double x = base + (k / 8.0) / scale;
                const float xf = static_cast<float>(x);
                const int frames = 1 << 15;
                std::vector<float> in(static_cast<size_t>(frames) * 2u, xf);
                const auto out = RenderDithered(in, bits, 1000u + static_cast<uint32_t>(k));
                double sum = 0, sum2 = 0;
                bool onGrid = true;
                for (size_t i = 0; i < out.size(); ++i) {
                    const double q = static_cast<double>(out[i]) * scale;
                    onGrid = onGrid && q == std::floor(q);
                    const double e = q - static_cast<double>(xf) * scale;
                    sum += e;
                    sum2 += e * e;
                }
                const double n = static_cast<double>(out.size());
                const double mean = sum / n, var = sum2 / n - mean * mean;
                if (std::fabs(mean) > 0.02 || std::fabs(var - 0.25) > 0.0125) {
                    std::fprintf(stderr, "  dither %d-bit base %.2f + %d/8 LSB: mean %.4f var %.4f\n", bits, base, k, mean, var);
                }
                CHECK(onGrid);
                CHECK(std::fabs(mean) < 0.02);
                CHECK(std::fabs(var - 0.25) < 0.0125);  // ±5 %
            }
        }
    }
}

/** Noise floor of a −60 dBFS sine: residual RMS = LSB/2 (−96.3 dB at 16, −144.5 dB at 24). */
void TestDitherNoiseFloorAndSpectrum() {
    for (int bits : {16, 24}) {
        const double lsb = bits == 24 ? 1.0 / 8388608.0 : 1.0 / 32768.0;
        const int frames = 1 << 17;
        std::vector<float> in(static_cast<size_t>(frames) * 2u);
        for (int i = 0; i < frames; ++i) {
            in[i * 2] = static_cast<float>(0.001 * std::sin(2 * kPi * 997.0 * i / 48000.0));
            in[i * 2 + 1] = static_cast<float>(0.001 * std::sin(2 * kPi * 1499.0 * i / 48000.0));
        }
        const auto out = RenderDithered(in, bits, 42u);
        std::vector<double> el(frames), er(frames);
        double sl = 0, sr = 0, slr = 0;
        for (int i = 0; i < frames; ++i) {
            el[i] = static_cast<double>(out[i * 2]) - in[i * 2];
            er[i] = static_cast<double>(out[i * 2 + 1]) - in[i * 2 + 1];
            sl += el[i] * el[i];
            sr += er[i] * er[i];
            slr += el[i] * er[i];
        }
        const double floorDb = Db(std::sqrt(sl / frames));
        const double expected = Db(0.5 * lsb);
        const double corr = slr / std::sqrt(sl * sr);
        std::printf("dither %d-bit noise floor: L %.2f dB, R %.2f dB (expected %.2f), L/R corr %.4f\n", bits, floorDb,
                    Db(std::sqrt(sr / frames)), expected, corr);
        CHECK_NEAR(floorDb, expected, 0.3);
        CHECK_NEAR(Db(std::sqrt(sr / frames)), expected, 0.3);
        CHECK(std::fabs(corr) < 0.01);  // uncorrelated L/R
        // Flat spectrum: averaged 1024-point periodogram, 8 equal bands within ±0.5 dB.
        const int nfft = 1024;
        std::vector<double> power(nfft / 2, 0.0);
        for (int blk = 0; blk + nfft <= frames; blk += nfft) {
            std::vector<std::complex<double>> a(nfft);
            for (int i = 0; i < nfft; ++i) a[i] = el[blk + i];
            Fft(a);
            for (int k = 0; k < nfft / 2; ++k) power[k] += std::norm(a[k]);
        }
        double total = 0;
        for (int k = 1; k < nfft / 2; ++k) total += power[k];
        const double perBin = total / (nfft / 2 - 1);
        for (int band = 0; band < 8; ++band) {
            double acc = 0;
            int count = 0;
            for (int k = std::max(1, band * nfft / 16); k < (band + 1) * nfft / 16; ++k, ++count) acc += power[k];
            CHECK_NEAR(Db(std::sqrt(acc / count / perBin)), 0.0, 0.5);
        }
    }
}

/** Dither runs only for delivered 16/24-bit integer output (R8.6-07, BN-202). */
void TestDitherOnlyWhenReducingDepth() {
    std::vector<float> in(4096 * 2);
    for (size_t i = 0; i < in.size(); ++i) in[i] = static_cast<float>(0.3 * std::sin(0.01 * static_cast<double>(i)));
    // Float delivery and 32-bit integer delivery (float32 carries 24 mantissa bits, so
    // int32 never loses precision): no dither, the unity chain is bit-exact.
    for (int bits : {0, 32}) {
        DspBus bus;
        DspParams p = Plain(48000);
        p.ditherOn = true;
        bus.SetDeliveredIntegerBits(bits);
        Setup(bus, p, 48000);
        CHECK(bus.IsUnity());
        std::vector<float> out(in.size());
        RunBlocks(bus, in.data(), out.data(), 4096);
        CHECK(out == in);
    }
    // 16 and 24 bits: dithered, so output differs from the plain rounded value somewhere.
    for (int bits : {16, 24}) {
        const double scale = bits == 24 ? 8388608.0 : 32768.0;
        const auto out = RenderDithered(in, bits, 3u);
        int differs = 0;
        for (size_t i = 0; i < in.size(); ++i) {
            if (static_cast<double>(out[i]) * scale != std::nearbyint(static_cast<double>(in[i]) * scale)) ++differs;
        }
        CHECK(differs > static_cast<int>(in.size() / 10));
    }
}

/** Dither off: integer-valued 16/24-bit PCM survives the bus and the converter exactly. */
void TestDitherOffIsBitTransparent() {
    uint32_t seed = 99u;
    auto next = [&seed]() { seed = seed * 1664525u + 1013904223u; return seed; };
    const int frames = 8192;
    std::vector<int16_t> pcm16(static_cast<size_t>(frames) * 2u);
    std::vector<float> in16(pcm16.size());
    for (size_t i = 0; i < pcm16.size(); ++i) {
        pcm16[i] = static_cast<int16_t>(next() >> 16);
        in16[i] = static_cast<float>(pcm16[i]) / 32768.f;
    }
    std::vector<float> in24(pcm16.size());
    std::vector<int32_t> pcm24(pcm16.size());
    for (size_t i = 0; i < pcm24.size(); ++i) {
        pcm24[i] = static_cast<int32_t>(next() >> 8) - 8388608;
        in24[i] = static_cast<float>(pcm24[i]) / 8388608.f;
    }
    for (int bits : {16, 24}) {
        DspBus bus;
        DspParams p = Plain(48000);
        p.ditherOn = false;
        bus.SetDeliveredIntegerBits(bits);
        Setup(bus, p, 48000);
        const auto& in = bits == 16 ? in16 : in24;
        std::vector<float> out(in.size());
        RunBlocks(bus, in.data(), out.data(), frames);
        CHECK(out == in);
        if (bits == 16) {
            std::vector<int16_t> back(out.size());
            ConvertFloatToI16(out.data(), back.data(), out.size());
            CHECK(back == pcm16);
        } else {
            std::vector<uint8_t> packed(out.size() * 3u);
            ConvertFloatToI24Packed(out.data(), packed.data(), out.size());
            bool same = true;
            for (size_t i = 0; i < out.size(); ++i) {
                int32_t v = packed[i * 3] | (packed[i * 3 + 1] << 8) | (packed[i * 3 + 2] << 16);
                if (v & 0x800000) v -= 0x1000000;
                same = same && v == pcm24[i];
            }
            CHECK(same);
        }
    }
}

/** R21.3-04: sample peak ≤ limiter ceiling after dither, at 16 and 24 bits. */
void TestPeakBelowCeilingAfterDither() {
    for (int bits : {16, 24}) {
        for (float ceilingDb : {-0.5f, -3.f, 0.f}) {
            const float ceiling = std::pow(10.f, ceilingDb / 20.f);
            DspBus bus;
            DspParams p = Plain(48000);
            p.limiterOn = true;
            p.limiterCeilingDb = ceilingDb;
            p.trimDb = 6.f;
            p.ditherOn = true;
            bus.SetDeliveredIntegerBits(bits);
            bus.SeedDither(5u);
            Setup(bus, p, 48000);
            // Start at the configured ceiling (a Stop snaps every smoother); otherwise the
            // first 20 ms legitimately ramp down from the −0.5 dB default.
            bus.RequestStop();
            const int frames = 96000;
            std::vector<float> in(static_cast<size_t>(frames) * 2u), out(in.size());
            for (int i = 0; i < frames; ++i) {
                const float s = ((i / 37) % 2) ? 1.f : -1.f;  // full-scale square (+6 dB after trim)
                in[i * 2] = s;
                in[i * 2 + 1] = -s;
            }
            RunBlocks(bus, in.data(), out.data(), frames);
            float peak = 0.f;
            for (float s : out) peak = std::max(peak, std::fabs(s));
            std::printf("dither %d-bit ceiling %.1f dB: peak %.9f (ceiling %.9f)\n", bits, ceilingDb, peak, ceiling);
            CHECK(peak <= ceiling);
            CHECK(peak > ceiling * 0.99f);
        }
    }
    // A ceiling ramp in either direction never lets dither exceed the lower end.
    for (float from : {-6.f, -0.5f}) {
        const float to = from < -1.f ? -0.5f : -6.f;
        DspBus bus;
        DspParams p = Plain(48000);
        p.limiterOn = false;  // the safety clip alone holds the ceiling
        p.limiterCeilingDb = from;
        p.ditherOn = true;
        bus.SetDeliveredIntegerBits(16);
        Setup(bus, p, 48000);
        std::vector<float> in(4096 * 2, 1.f), out(in.size());
        RunBlocks(bus, in.data(), out.data(), 4096);
        p.limiterCeilingDb = to;
        bus.Configure(p);
        RunBlocks(bus, in.data(), out.data(), 4096);
        const float lo = std::pow(10.f, std::min(from, to) / 20.f), hi = std::pow(10.f, std::max(from, to) / 20.f);
        float peak = 0.f;
        for (float s : out) peak = std::max(peak, std::fabs(s));
        CHECK(peak <= hi);
        CHECK(std::fabs(out.back()) <= std::pow(10.f, to / 20.f));
        (void)lo;
    }
}

/** Same seed through SeedDither → identical dithered output; a new seed changes it. */
void TestBusDitherIsSeedable() {
    std::vector<float> in(4096 * 2);
    for (size_t i = 0; i < in.size(); ++i) in[i] = static_cast<float>(0.2 * std::sin(0.003 * static_cast<double>(i)));
    const auto a = RenderDithered(in, 16, 77u);
    const auto b = RenderDithered(in, 16, 77u);
    const auto c = RenderDithered(in, 16, 78u);
    CHECK(a == b);
    CHECK(a != c);
}

// ---------------------------------------------------------------------------
// Zipper-free parameter changes outside the reverb (§8.3, R21.3-04)
// ---------------------------------------------------------------------------

/**
 * Steps one parameter at a block boundary while a 1 kHz sine plays; the output's
 * sample-to-sample difference never exceeds the steepest slope a sine of the larger
 * of the before/after levels can have (plus 10 %). A hard step jumps by up to the
 * full amplitude, about 7× that bound.
 */
template <typename Change>
void CheckNoZipper(const char* name, Change change, float levelAfter, bool decorrelated = false) {
    const int rate = 48000, frames = 24000;
    const double hz = 1000.0, amp = 0.25;
    DspBus bus;
    DspParams p = Plain(rate);
    Setup(bus, p, rate);
    std::vector<float> in(static_cast<size_t>(frames) * 2u), out(in.size());
    for (int i = 0; i < frames; ++i) {
        const double ph = 2 * kPi * hz * i / rate;
        in[i * 2] = static_cast<float>(amp * std::sin(ph));
        in[i * 2 + 1] = static_cast<float>(amp * (decorrelated ? std::cos(ph) : std::sin(ph)));
    }
    const int at = 12 * kBlock;  // 3072, a block boundary near a crest
    for (int off = 0; off < frames; off += kBlock) {
        if (off == at) {
            change(bus, p);
            bus.Configure(p);
        }
        const int n = std::min(kBlock, frames - off);
        bus.SourceFramesFor(n);
        bus.Process(in.data() + off * 2, n, out.data() + off * 2, n, 2);
    }
    const double slope = std::max(1.0, static_cast<double>(levelAfter)) * amp * 2 * kPi * hz / rate * 1.1;
    double maxJump = 0;
    for (int ch = 0; ch < 2; ++ch) {
        for (int i = 1; i < frames; ++i) {
            maxJump = std::max(maxJump, std::fabs(static_cast<double>(out[i * 2 + ch]) - out[(i - 1) * 2 + ch]));
        }
    }
    std::printf("zipper %-18s max jump %.5f (bound %.5f)\n", name, maxJump, slope);
    CHECK(maxJump <= slope);
}

void TestParameterChangesAreZipperFree() {
    CheckNoZipper("trim +6", [](DspBus&, DspParams& p) { p.trimDb = 6.f; }, 2.f);
    CheckNoZipper("rg -9 / preamp +3", [](DspBus&, DspParams& p) { p.rgGainDb = -9.f; p.rgPreampDb = 3.f; }, 1.f);
    CheckNoZipper("eq preamp -12", [](DspBus&, DspParams& p) { p.eqEnabled = true; p.eqPreampDb = -12.f; }, 1.f);
    CheckNoZipper("eq band 0->+9", [](DspBus&, DspParams& p) {
        p.eqEnabled = true;
        p.eqBandCount = 1;
        p.eqBands[0] = Band(EqBandType::Peak, 1000.f, 9.f, 1.f);
    }, 2.82f);
    CheckNoZipper("balance -> -1", [](DspBus&, DspParams& p) { p.balance = -1.f; }, 1.f);
    CheckNoZipper("width -> 0", [](DspBus&, DspParams& p) { p.width = 0.f; }, 1.f, true);
    CheckNoZipper("width -> 2", [](DspBus&, DspParams& p) { p.width = 2.f; }, 2.f, true);
    CheckNoZipper("mono on", [](DspBus&, DspParams& p) { p.mono = true; }, 1.f, true);
    CheckNoZipper("output gain 0.25", [](DspBus&, DspParams& p) { p.masterVolume = 0.25f; }, 1.f);
    CheckNoZipper("isolation left", [](DspBus& bus, DspParams&) {
        bus.SetPracticeOverlay(1, false, 120.f, 4, 4, 0, 0.8f, 0);
    }, 1.f, true);
}

/** R8.1-05 balance law: linear attenuation of the opposite channel, 0 dB at centre. */
void TestBalanceLaw() {
    for (float bal : {-1.f, -0.5f, 0.f, 0.25f, 1.f}) {
        DspBus bus;
        DspParams p = Plain(48000);
        p.balance = bal;
        Setup(bus, p, 48000);
        std::vector<float> in(2048 * 2, 0.5f), out(in.size());
        RunBlocks(bus, in.data(), out.data(), 2048);
        const float gl = bal > 0.f ? 1.f - bal : 1.f, gr = bal < 0.f ? 1.f + bal : 1.f;
        CHECK_NEAR(out[2047 * 2], 0.5 * gl, 1e-6);
        CHECK_NEAR(out[2047 * 2 + 1], 0.5 * gr, 1e-6);
    }
}

}  // namespace

int main() {
    TestEqReferenceAnchors();
    TestEqMagnitudeMatchesAnalyticBiquad();
    TestDitherGeneratorIsTriangularAndWhite();
    TestDitherErrorIsSignalIndependent();
    TestDitherNoiseFloorAndSpectrum();
    TestDitherOnlyWhenReducingDepth();
    TestDitherOffIsBitTransparent();
    TestPeakBelowCeilingAfterDither();
    TestBusDitherIsSeedable();
    TestParameterChangesAreZipperFree();
    TestBalanceLaw();
    std::printf("dsp correctness checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
