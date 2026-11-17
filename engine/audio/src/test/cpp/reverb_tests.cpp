// §12 / §21.3 R21.3-12 Dattorro plate checks: RT60 per built-in preset across
// 44.1/48/96/192 kHz, length scaling, wet normalization (R12-11), toggle tail
// and cleared restart (R8.3-04), smoothing, flush (§8.10) and no allocation
// after construction (R12-10).
#include "dsp_reverb.h"

#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <new>
#include <vector>

static std::atomic<bool> counting{false};
static std::atomic<int> allocations{0};
void* operator new(std::size_t n) {
    if (counting.load()) ++allocations;
    if (void* p = std::malloc(n ? n : 1)) return p;
    throw std::bad_alloc();
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }

using namespace trackforge;

static int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s\n", __LINE__, #x); ++failures; } } while (0)

namespace {

struct Preset { const char* name; float size, decay, preMs, dampKHz, diffPct, wet, dry, lowCut; };
// §12 R12-12 table.
const Preset kPresets[] = {
    {"Room", 0.5f, 0.45f, 8.f, 3.9f, 55.f, 0.18f, 1.0f, 100.f},
    {"Studio", 0.7f, 0.9f, 15.f, 5.2f, 65.f, 0.20f, 1.0f, 80.f},
    {"Hall", 1.2f, 2.2f, 30.f, 6.0f, 75.f, 0.28f, 1.0f, 70.f},
    {"Plate", 1.0f, 1.6f, 12.f, 7.0f, 80.f, 0.30f, 1.0f, 90.f},
    {"Cathedral", 1.5f, 5.5f, 45.f, 4.5f, 85.f, 0.35f, 0.95f, 60.f},
};

ReverbParams FromPreset(const Preset& p) {
    ReverbParams r;
    r.enabled = true;
    r.size = p.size;
    r.decaySec = p.decay;
    r.preDelayMs = p.preMs;
    r.dampingHz = p.dampKHz * 1000.f;
    r.diffusion = p.diffPct / 100.f;
    r.wet = p.wet;
    r.dry = p.dry;
    r.wetLowCutHz = p.lowCut;
    return r;
}

/** RBJ constant-peak band-pass, one octave around [fc]. */
struct BandPass {
    double b0, b2, a1, a2, z1 = 0, z2 = 0;
    BandPass(double fc, double fs) {
        const double w = 2.0 * 3.14159265358979323846 * fc / fs;
        const double alpha = std::sin(w) / (2.0 * 1.414);
        const double a0 = 1.0 + alpha;
        b0 = alpha / a0;
        b2 = -alpha / a0;
        a1 = -2.0 * std::cos(w) / a0;
        a2 = (1.0 - alpha) / a0;
    }
    double Process(double x) {
        const double y = b0 * x + z1;
        z1 = -a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
};

/** T30-derived RT60 from a Schroeder EDC (linear fit between −5 and −35 dB). */
double T30(const std::vector<double>& h, int fs) {
    std::vector<double> edc(h.size());
    double acc = 0.0;
    for (size_t i = h.size(); i-- > 0;) {
        acc += h[i] * h[i];
        edc[i] = acc;
    }
    const double e0 = edc[0];
    double sx = 0, sy = 0, sxx = 0, sxy = 0;
    int n = 0;
    for (size_t i = 0; i < h.size(); ++i) {
        const double db = 10.0 * std::log10(edc[i] / e0 + 1e-300);
        if (db > -5.0) continue;
        if (db < -35.0) break;
        const double t = static_cast<double>(i) / fs;
        sx += t; sy += db; sxx += t * t; sxy += t * db; ++n;
    }
    if (n < 2) return 0.0;
    const double slope = (n * sxy - sx * sy) / (n * sxx - sx * sx);  // dB/s
    return -60.0 / slope;
}

double MeasureRt60(const Preset& p, int fs) {
    PlateReverb rv;
    ReverbParams r = FromPreset(p);
    r.wet = 1.f;
    r.dry = 0.f;
    rv.Configure(r, fs);
    rv.Configure(r, fs);  // settle: Configure twice snaps nothing, so run ramps out
    const int len = static_cast<int>((1.6 * p.decay + 0.3) * fs);
    std::vector<float> buf(4096 * 2, 0.f);
    // Let the 20 ms enable ramps finish on silence.
    for (int i = 0; i < fs / 10; i += 1024) rv.Process(buf.data(), 1024, 2);
    std::vector<double> h;
    h.reserve(static_cast<size_t>(len));
    BandPass bp(1000.0, fs);
    int done = 0;
    bool first = true;
    while (done < len) {
        const int n = std::min(1024, len - done);
        std::fill(buf.begin(), buf.begin() + n * 2, 0.f);
        if (first) { buf[0] = 1.f; buf[1] = 1.f; first = false; }
        rv.Process(buf.data(), n, 2);
        for (int i = 0; i < n; ++i) h.push_back(bp.Process(buf[static_cast<size_t>(i) * 2]));
        done += n;
    }
    return T30(h, fs);
}

/** Paul Kellet's economy pink noise. */
struct Pink {
    uint32_t s = 22222;
    double b0 = 0, b1 = 0, b2 = 0;
    float Next() {
        s = s * 1664525u + 1013904223u;
        const double white = (static_cast<double>(s >> 8) / 8388608.0 - 1.0) * 0.5;
        b0 = 0.99765 * b0 + white * 0.0990460;
        b1 = 0.96300 * b1 + white * 0.2965164;
        b2 = 0.57000 * b2 + white * 1.0526913;
        return static_cast<float>(b0 + b1 + b2 + white * 0.1848);
    }
};

void Rt60Matrix() {
    for (const auto& p : kPresets) {
        for (int fs : {44100, 48000, 96000, 192000}) {
            const double rt = MeasureRt60(p, fs);
            const double err = (rt - p.decay) / p.decay;
            std::printf("RT60 %-9s %6d Hz: %.3f s (target %.2f, %+.1f%%)\n", p.name, fs, rt, p.decay, err * 100.0);
            CHECK(std::fabs(err) <= 0.05);
        }
    }
    // Off-table (Custom) settings: the RT60 fit was tuned on the presets, so these
    // only guard against it collapsing elsewhere (looser ±10%).
    const Preset custom[] = {
        {"Custom-a", 1.0f, 3.0f, 10.f, 6.f, 70.f, 0.3f, 1.f, 80.f},
        {"Custom-b", 0.3f, 8.0f, 0.f, 10.f, 50.f, 0.3f, 1.f, 80.f},
        {"Custom-c", 1.5f, 1.2f, 20.f, 5.f, 90.f, 0.3f, 1.f, 80.f},
    };
    for (const auto& p : custom) {
        const double rt = MeasureRt60(p, 48000);
        const double err = (rt - p.decay) / p.decay;
        std::printf("RT60 %-9s  48000 Hz: %.3f s (target %.2f, %+.1f%%)\n", p.name, rt, p.decay, err * 100.0);
        CHECK(std::fabs(err) <= 0.10);
    }
}

void LengthScaling() {
    PlateReverb rv;
    ReverbParams r;
    r.enabled = true;
    r.size = 1.5f;
    rv.Configure(r, 192000);
    CHECK(rv.TankLength(0, 1) == static_cast<int>(std::lround(4453.0 * 1.5 * 192000 / 29761.0)));
    CHECK(rv.TankLength(1, 3) == static_cast<int>(std::lround(3163.0 * 1.5 * 192000 / 29761.0)));
    r.size = 0.3f;
    PlateReverb small;
    small.Configure(r, 44100);
    CHECK(small.TankLength(1, 0) == static_cast<int>(std::lround(908.0 * 0.3 * 44100 / 29761.0)));
    // Out-of-range size clamps to 0.3–1.5.
    r.size = 9.f;
    PlateReverb clamped;
    clamped.Configure(r, 48000);
    CHECK(clamped.Params().size == 1.5f);
    // Legacy 0–1 damping migrates as fc = 20 kHz × 0.05^d.
    ReverbParams legacy;
    legacy.dampingHz = 0.f;
    legacy.damping = 1.f;
    PlateReverb lg;
    lg.Configure(legacy, 48000);
    CHECK(std::fabs(lg.Params().dampingHz - 1000.f) < 1.f);
}

void WetNormalization() {
    for (const auto& p : kPresets) {
        PlateReverb rv;
        ReverbParams r = FromPreset(p);
        r.wet = 1.f;
        r.dry = 0.f;
        rv.Configure(r, 48000);
        Pink pink;
        const int frames = 48000 * 8;
        std::vector<float> buf(1024 * 2);
        double inSq = 0, outSq = 0;
        for (int done = 0; done < frames; done += 1024) {
            double blockIn = 0;
            for (int i = 0; i < 1024; ++i) {
                const float v = pink.Next() * 0.25f;
                buf[static_cast<size_t>(i) * 2] = v;
                buf[static_cast<size_t>(i) * 2 + 1] = v;
                blockIn += 2.0 * v * v;
            }
            rv.Process(buf.data(), 1024, 2);
            if (done < 48000 * 2) continue;  // measure the steady state
            inSq += blockIn;
            for (float v : buf) outSq += static_cast<double>(v) * v;
        }
        const double ratio = std::sqrt(outSq / inSq);
        std::printf("wet/dry RMS %-9s %.3f (%.2f dB)\n", p.name, ratio, 20.0 * std::log10(ratio));
        CHECK(ratio <= 1.0);
        CHECK(ratio > 0.05);  // still audible
    }
}

void ToggleTailAndRestart() {
    PlateReverb rv;
    ReverbParams r = FromPreset(kPresets[4]);  // Cathedral: long tail
    rv.Configure(r, 48000);
    std::vector<float> buf(512 * 2);
    Pink pink;
    for (int i = 0; i < 100; ++i) {
        for (auto& v : buf) v = pink.Next() * 0.3f;
        rv.Process(buf.data(), 512, 2);
    }
    r.enabled = false;
    rv.Configure(r, 48000);
    CHECK(rv.IsActive());  // the tail keeps running after reverb-off
    // 200 ms later the input is muted but the tail is still audible.
    for (int i = 0; i < 19; ++i) { std::fill(buf.begin(), buf.end(), 0.f); rv.Process(buf.data(), 512, 2); }
    double tail = 0;
    for (float v : buf) tail = std::max(tail, static_cast<double>(std::fabs(v)));
    CHECK(tail > 1e-3);
    CHECK(rv.IsActive());
    // Eventually below −90 dBFS → cleared and hard-bypassed: output == input.
    int blocks = 0;
    while (rv.IsActive() && blocks < 48000 * 30 / 512) {
        std::fill(buf.begin(), buf.end(), 0.f);
        rv.Process(buf.data(), 512, 2);
        ++blocks;
    }
    CHECK(!rv.IsActive());
    CHECK(rv.Idle());
    for (int i = 0; i < 1024; ++i) buf[static_cast<size_t>(i % 1024)] = 0.f;
    for (size_t i = 0; i < buf.size(); ++i) buf[i] = 0.1f * static_cast<float>(i % 7);
    std::vector<float> copy = buf;
    rv.Process(buf.data(), 512, 2);
    CHECK(buf == copy);
    // Reverb-on starts from cleared state: silence in → exact silence out.
    r.enabled = true;
    rv.Configure(r, 48000);
    std::fill(buf.begin(), buf.end(), 0.f);
    rv.Process(buf.data(), 512, 2);
    for (float v : buf) CHECK(v == 0.f);
}

/** Sine in, parameter step mid-stream: no first-difference spike (zipper-free). */
double MaxStep(PlateReverb& rv, std::vector<float>& sig, int start, int frames) {
    double m = 0;
    float prev = sig[static_cast<size_t>(start) * 2];
    rv.Process(sig.data() + static_cast<size_t>(start) * 2, frames, 2);
    for (int i = 0; i < frames; ++i) {
        const float v = sig[static_cast<size_t>(start + i) * 2];
        if (i > 0) m = std::max(m, static_cast<double>(std::fabs(v - prev)));
        prev = v;
    }
    return m;
}

void Smoothing() {
    const int fs = 48000;
    for (int which = 0; which < 4; ++which) {
        PlateReverb rv;
        ReverbParams r = FromPreset(kPresets[3]);
        rv.Configure(r, fs);
        std::vector<float> sig(static_cast<size_t>(fs) * 2);
        for (int i = 0; i < fs; ++i) {
            const float v = 0.4f * std::sin(2.f * 3.14159265f * 220.f * i / fs);
            sig[static_cast<size_t>(i) * 2] = sig[static_cast<size_t>(i) * 2 + 1] = v;
        }
        const double before = MaxStep(rv, sig, 0, fs / 2);
        switch (which) {
            case 0: r.wet = 1.f; r.dry = 0.2f; break;
            case 1: r.preDelayMs = 150.f; break;
            case 2: r.size = 0.4f; break;
            case 3: r.decaySec = 9.f; r.dampingHz = 15000.f; r.diffusion = 0.1f; r.wetLowCutHz = 900.f; break;
        }
        rv.Configure(r, fs);
        const double after = MaxStep(rv, sig, fs / 2, fs / 2);
        std::printf("smoothing case %d: max step %.4f before, %.4f after\n", which, before, after);
        CHECK(after < before * 3.0 + 0.01);
    }
}

void FlushClears() {
    PlateReverb rv;
    ReverbParams r = FromPreset(kPresets[2]);
    rv.Configure(r, 48000);
    std::vector<float> buf(480 * 2);
    Pink pink;
    for (int i = 0; i < 100; ++i) {
        for (auto& v : buf) v = pink.Next() * 0.3f;
        rv.Process(buf.data(), 480, 2);
    }
    rv.Flush();
    // 30 ms fade, then cleared: zero in → zero out from ~31 ms on.
    for (int i = 0; i < 4; ++i) { std::fill(buf.begin(), buf.end(), 0.f); rv.Process(buf.data(), 480, 2); }
    for (int i = 0; i < 10; ++i) {
        std::fill(buf.begin(), buf.end(), 0.f);
        rv.Process(buf.data(), 480, 2);
        for (float v : buf) CHECK(v == 0.f);
    }
    CHECK(rv.IsActive());  // still enabled: new input reverberates again
}

/**
 * A live size change fades, rebuilds the lengths and fades back in. The decay
 * gain must land on the new loop time (RT60 held), not the old size's.
 */
void SizeChangeKeepsRt60() {
    const int fs = 48000;
    ReverbParams r = FromPreset(kPresets[3]);  // Plate, size 1.0
    PlateReverb live;
    live.Configure(r, fs);
    std::vector<float> buf(512 * 2, 0.f);
    for (int i = 0; i < 20; ++i) live.Process(buf.data(), 512, 2);
    r.size = 1.5f;
    live.Configure(r, fs);  // not idle: faded rebuild
    for (int i = 0; i < 20; ++i) { std::fill(buf.begin(), buf.end(), 0.f); live.Process(buf.data(), 512, 2); }
    PlateReverb fresh;
    fresh.Configure(r, fs);
    CHECK(live.TankLength(0, 1) == fresh.TankLength(0, 1));
    std::printf("size change decay gain %.6f, fresh %.6f\n", live.DecayGain(), fresh.DecayGain());
    CHECK(std::fabs(live.DecayGain() - fresh.DecayGain()) < 1e-6f);
}

/** Non-finite parameters clamp into range; the output stays finite. */
void NonFiniteParamsClamp() {
    const float nan = std::nanf("");
    PlateReverb rv;
    ReverbParams r = FromPreset(kPresets[0]);
    r.size = nan;
    r.decaySec = nan;
    r.dampingHz = nan;
    r.damping = nan;
    r.diffusion = nan;
    r.wet = nan;
    r.dry = nan;
    r.preDelayMs = nan;
    r.wetLowCutHz = INFINITY;
    rv.Configure(r, 48000);
    CHECK(rv.Params().size == PlateReverb::kMinSize);
    CHECK(std::isfinite(rv.Params().decaySec));
    CHECK(std::isfinite(rv.Params().dampingHz));
    CHECK(rv.Params().wetLowCutHz == 1000.f);
    std::vector<float> buf(512 * 2);
    Pink pink;
    bool finite = true;
    for (int i = 0; i < 50; ++i) {
        for (auto& v : buf) v = pink.Next() * 0.3f;
        rv.Process(buf.data(), 512, 2);
        for (float v : buf) finite = finite && std::isfinite(v);
    }
    CHECK(finite);
}

void NoAllocation() {
    PlateReverb rv;
    ReverbParams r = FromPreset(kPresets[4]);
    std::vector<float> buf(256 * 2, 0.1f);
    counting = true;
    rv.Configure(r, 192000);
    rv.Process(buf.data(), 256, 2);
    rv.SetSampleRate(44100);
    r.size = 0.3f;
    r.preDelayMs = 200.f;
    rv.Configure(r, 96000);
    rv.Process(buf.data(), 256, 2);
    rv.Flush();
    rv.Process(buf.data(), 256, 2);
    counting = false;
    CHECK(allocations.load() == 0);
}

}  // namespace

int main() {
    LengthScaling();
    Rt60Matrix();
    WetNormalization();
    ToggleTailAndRestart();
    Smoothing();
    FlushClears();
    SizeChangeKeepsRt60();
    NonFiniteParamsClamp();
    NoAllocation();
    std::printf("reverb checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
