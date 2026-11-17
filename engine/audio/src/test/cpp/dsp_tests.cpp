// Host tests for the §8.1 DSP bus: graph order, pan law, clip protection,
// limiter ceiling guarantee and parameter smoothing. Deterministic, no threads.
#include "dsp_bus.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <vector>

using namespace trackforge;

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)
#define CHECK_NEAR(a, b, eps) do { const double va = (a), vb = (b); if (std::fabs(va - vb) > (eps)) { std::fprintf(stderr, "FAIL %s:%d: %s=%g vs %s=%g\n", __FILE__, __LINE__, #a, va, #b, vb); ++failures; } } while (0)

constexpr int kRate = 48000;
constexpr int kBlock = 256;

/** A plain chain: everything identity, limiter/dither off. */
DspParams Plain() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    p.sampleRate = kRate;
    return p;
}

/** Feeds interleaved stereo [in] through [bus] block by block, the way the callback does. */
std::vector<float> Run(DspBus& bus, const std::vector<float>& in) {
    std::vector<float> out(in.size(), 0.f);
    const int frames = static_cast<int>(in.size() / 2);
    for (int off = 0; off < frames; off += kBlock) {
        const int n = std::min(kBlock, frames - off);
        const int src = bus.SourceFramesFor(n);
        CHECK(src == n);
        bus.Process(in.data() + off * 2, n, out.data() + off * 2, n, 2);
    }
    return out;
}

std::vector<float> Constant(int frames, float l, float r) {
    std::vector<float> v(static_cast<size_t>(frames) * 2u);
    for (int i = 0; i < frames; ++i) { v[i * 2] = l; v[i * 2 + 1] = r; }
    return v;
}

std::vector<float> Sine(int frames, float amp, float hz, bool correlated = true) {
    std::vector<float> v(static_cast<size_t>(frames) * 2u);
    for (int i = 0; i < frames; ++i) {
        const float s = amp * std::sin(6.283185307f * hz * static_cast<float>(i) / kRate);
        v[i * 2] = s;
        v[i * 2 + 1] = correlated ? s : -s;
    }
    return v;
}

float PeakAbs(const std::vector<float>& v, size_t from = 0) {
    float m = 0.f;
    for (size_t i = from; i < v.size(); ++i) m = std::max(m, std::fabs(v[i]));
    return m;
}

void Configure(DspBus& bus, const DspParams& p) {
    bus.Configure(p);
    bus.SourceFramesFor(0);  // buffer boundary: consume the published snapshot
}

void TestUnityIsBitExact() {
    DspBus bus;
    Configure(bus, Plain());
    CHECK(bus.IsUnity());
    const auto in = Sine(4096, 0.9f, 997.f, false);
    const auto out = Run(bus, in);
    CHECK(out == in);
}

void TestBalanceIsUnityAtCentreAndLinear() {
    DspBus bus;
    DspParams p = Plain();
    p.width = 1.f;
    p.balance = 0.f;
    p.limiterOn = true;      // force the full chain; ceiling 0 dB, content well below
    p.limiterCeilingDb = 0.f;
    Configure(bus, p);
    const auto in = Constant(4096, 0.25f, 0.5f);
    auto out = Run(bus, in);
    // Centre balance passes both channels at unity (after the limiter delay).
    CHECK_NEAR(out[out.size() - 2], 0.25f, 0.f);
    CHECK_NEAR(out[out.size() - 1], 0.5f, 0.f);

    p.balance = 0.5f;  // attenuate the opposite (left) channel linearly
    Configure(bus, p);
    out = Run(bus, in);
    CHECK_NEAR(out[out.size() - 2], 0.125f, 1e-6);
    CHECK_NEAR(out[out.size() - 1], 0.5f, 1e-6);

    p.balance = -1.f;
    Configure(bus, p);
    out = Run(bus, in);
    CHECK_NEAR(out[out.size() - 2], 0.25f, 1e-6);
    CHECK_NEAR(out[out.size() - 1], 0.f, 1e-6);
}

void TestMonoKeepsCorrelatedLevel() {
    DspBus bus;
    DspParams p = Plain();
    p.mono = true;
    Configure(bus, p);
    const auto in = Sine(8192, 0.5f, 440.f, true);
    const auto out = Run(bus, in);
    for (size_t i = 4096; i < out.size(); ++i) CHECK_NEAR(out[i], in[i], 1e-6);
}

void TestIsolationRunsBeforeMono() {
    // §11 / isolation-order gap: L=1, R=0, keep RIGHT only, mono on → silence.
    DspBus bus;
    DspParams p = Plain();
    p.mono = true;
    Configure(bus, p);
    bus.SetPracticeOverlay(/*iso=*/2, false, 120.f, 4, 4, 0, 0.f, 0);
    bus.SourceFramesFor(0);
    const auto out = Run(bus, Constant(8192, 0.5f, 0.f));
    CHECK(PeakAbs(out, 4096 * 2) == 0.f);
}

void TestClipProtectionOnlyClampsReplayGain() {
    // Trim +6 dB with an unknown peak is applied in full.
    {
        DspBus bus;
        DspParams p = Plain();
        p.trimDb = 6.f;
        p.rgPeak = 0.f;
        p.clipProtection = true;
        Configure(bus, p);
        const auto out = Run(bus, Constant(8192, 0.1f, 0.1f));
        CHECK_NEAR(out.back(), 0.1f * std::pow(10.f, 6.f / 20.f), 1e-5);
    }
    // RG +8 dB with peak 0.9 is limited to 1/0.9.
    {
        DspBus bus;
        DspParams p = Plain();
        p.rgGainDb = 8.f;
        p.rgPeak = 0.9f;
        Configure(bus, p);
        const auto out = Run(bus, Constant(8192, 0.5f, 0.5f));
        CHECK_NEAR(out.back(), 0.5f / 0.9f, 1e-5);
    }
    // Unknown peak with the limiter on: RG boost passes (the limiter guards).
    {
        DspBus bus;
        DspParams p = Plain();
        p.limiterOn = true;
        p.limiterCeilingDb = 0.f;
        p.rgGainDb = 6.f;
        Configure(bus, p);
        const auto out = Run(bus, Constant(8192, 0.1f, 0.1f));
        CHECK_NEAR(out.back(), 0.1f * std::pow(10.f, 6.f / 20.f), 1e-5);
    }
    // Unknown peak with the limiter off: positive RG capped at 0 dB, trim still applies.
    {
        DspBus bus;
        DspParams p = Plain();
        p.rgGainDb = 8.f;
        p.trimDb = 6.f;
        Configure(bus, p);
        const auto out = Run(bus, Constant(8192, 0.1f, 0.1f));
        CHECK_NEAR(out.back(), 0.1f * std::pow(10.f, 6.f / 20.f), 1e-5);
    }
}

void TestLimiterGuaranteesCeiling() {
    const float ceilingDb = -0.5f;
    const float ceiling = std::pow(10.f, ceilingDb / 20.f);
    DspParams p = Plain();
    p.limiterOn = true;
    p.limiterCeilingDb = ceilingDb;
    p.trimDb = 6.f;  // +6 dB into the limiter

    // Impulse train at 0 dBFS (+6 dB after trim).
    {
        DspBus bus;
        Configure(bus, p);
        auto in = Constant(48000, 0.f, 0.f);
        for (int i = 0; i < 48000; i += 997) { in[i * 2] = 1.f; in[i * 2 + 1] = -1.f; }
        const auto out = Run(bus, in);
        CHECK(PeakAbs(out) <= ceiling + 1e-7f);
        CHECK(PeakAbs(out) > ceiling * 0.9f);  // and it is not simply muting
    }
    // Square wave at 0 dBFS (+6 dB after trim), including the fast edges.
    {
        DspBus bus;
        Configure(bus, p);
        std::vector<float> in(96000 * 2);
        for (int i = 0; i < 96000; ++i) {
            const float s = ((i / 37) % 2) ? 1.f : -1.f;
            in[i * 2] = s;
            in[i * 2 + 1] = s;
        }
        const auto out = Run(bus, in);
        CHECK(PeakAbs(out) <= ceiling + 1e-7f);
    }
    // The limiter alone (no safety clip help): ceiling 0 dB, still guaranteed.
    {
        DspBus bus;
        DspParams q = p;
        q.limiterCeilingDb = 0.f;
        Configure(bus, q);
        auto in = Sine(48000, 1.f, 50.f);
        const auto out = Run(bus, in);
        CHECK(PeakAbs(out) <= 1.f + 1e-7f);
    }
}

void TestLimiterNotSafetyClipDoesTheWork() {
    // The final safety clip would also hold the ceiling, so prove the limiter itself
    // keeps the signal below it: a hard clip would pin ~2/3 of a +6 dB sine to the
    // ceiling, the lookahead limiter only touches it at the crests.
    const float ceiling = std::pow(10.f, -0.5f / 20.f);
    DspBus bus;
    DspParams p = Plain();
    p.limiterOn = true;
    p.limiterCeilingDb = -0.5f;
    p.trimDb = 6.f;
    Configure(bus, p);
    const auto out = Run(bus, Sine(48000, 1.f, 50.f));
    size_t pinned = 0, counted = 0;
    for (size_t i = 4800 * 2; i < out.size(); ++i, ++counted) {
        if (std::fabs(out[i]) >= ceiling - 1e-6f) ++pinned;
    }
    CHECK(PeakAbs(out) <= ceiling + 1e-7f);
    CHECK(pinned * 100 < counted);  // < 1 % of samples at the ceiling
}

void TestLimiterTransparentBelowCeiling() {
    // R8.8-05: content peaking ≤ −3 dBFS passes bit-exact after the lookahead delay.
    DspBus bus;
    DspParams p = Plain();
    p.limiterOn = true;
    Configure(bus, p);
    const int delay = bus.LimiterDelayFrames();
    CHECK(delay == 240);  // 5 ms at 48 kHz
    const auto in = Sine(8192, 0.7f, 997.f, false);
    const auto out = Run(bus, in);
    for (int i = delay; i < 8192; ++i) {
        CHECK(out[i * 2] == in[(i - delay) * 2]);
        CHECK(out[i * 2 + 1] == in[(i - delay) * 2 + 1]);
    }
}

void TestEqStepIsSmoothed() {
    // §8.3 smoothing: an EQ step 0 → +12 dB mid-stream causes no sample jump.
    DspBus bus;
    DspParams p = Plain();
    p.eqEnabled = true;
    p.eqBandCount = 1;
    p.eqBands[0] = EqBandParams{EqBandType::Peak, 1000.f, 0.f, 1.f, true};
    Configure(bus, p);
    const int frames = 48000;
    // 998.4375 Hz puts the step at frame 12800 exactly on a sine crest (worst case).
    const auto in = Sine(frames, 0.1f, 998.4375f);
    std::vector<float> out(in.size());
    float maxJump = 0.f;
    for (int off = 0; off < frames; off += kBlock) {
        if (off == 12800) {
            p.eqBands[0].gainDb = 12.f;
            bus.Configure(p);
        }
        const int n = std::min(kBlock, frames - off);
        bus.SourceFramesFor(n);
        bus.Process(in.data() + off * 2, n, out.data() + off * 2, n, 2);
    }
    for (int i = 1; i < frames; ++i) maxJump = std::max(maxJump, std::fabs(out[i * 2] - out[(i - 1) * 2]));
    std::printf("eq step max sample jump=%g\n", maxJump);
    // Steady state after +12 dB: amplitude ≈ 0.4 → max slope 0.4·2π·1000/48000 ≈ 0.052.
    CHECK(maxJump < 0.06f);
    CHECK(PeakAbs(out, static_cast<size_t>(40000) * 2) > 0.35f);
}

void TestUnrelatedChangeKeepsEqState() {
    // dsp-parameter-smoothing: a reconfigure that does not touch the EQ must not
    // reset its filter state. Two buses, one receiving an unrelated change mid-run,
    // must stay bit-identical on the left channel.
    DspParams p = Plain();
    p.eqEnabled = true;
    p.eqBandCount = 1;
    p.eqBands[0] = EqBandParams{EqBandType::LowShelf, 100.f, 12.f, 0.7f, true};
    DspBus a, b;
    Configure(a, p);
    Configure(b, p);
    const auto in = Sine(19200, 0.05f, 80.f);
    std::vector<float> outA(in.size()), outB(in.size());
    for (int off = 0; off < 19200; off += kBlock) {
        if (off == 9984) {
            DspParams q = p;
            q.limiterCeilingDb = -1.f;   // safety-clip ceiling only; content is far below
            q.reverb.decaySec = 3.f;     // reverb stays disabled
            a.Configure(q);
        }
        const int n = std::min(kBlock, 19200 - off);
        a.SourceFramesFor(n);
        b.SourceFramesFor(n);
        a.Process(in.data() + off * 2, n, outA.data() + off * 2, n, 2);
        b.Process(in.data() + off * 2, n, outB.data() + off * 2, n, 2);
    }
    CHECK(outA == outB);
}

void TestGainRampHasNoStep() {
    DspBus bus;
    DspParams p = Plain();
    Configure(bus, p);
    const auto in = Constant(9600, 0.5f, 0.5f);
    std::vector<float> out(in.size());
    for (int off = 0; off < 9600; off += kBlock) {
        if (off == 2560) {
            p.balance = 1.f;   // left fades to silence
            p.trimDb = -6.f;
            bus.Configure(p);
        }
        const int n = std::min(kBlock, 9600 - off);
        bus.SourceFramesFor(n);
        bus.Process(in.data() + off * 2, n, out.data() + off * 2, n, 2);
    }
    float maxJump = 0.f;
    for (int i = 1; i < 9600; ++i) maxJump = std::max(maxJump, std::fabs(out[i * 2] - out[(i - 1) * 2]));
    CHECK(maxJump < 0.01f);  // 0.5 over a 960-sample ramp ≈ 0.0005 per sample
    CHECK(out[9599 * 2] == 0.f);
}

void TestStageReturnsToBitExactBypass() {
    // Ramps that land on identity must hard-bypass again (R8.1-06).
    DspBus bus;
    DspParams p = Plain();
    p.balance = 0.4f;
    p.eqEnabled = true;
    p.eqBandCount = 1;
    p.eqBands[0] = EqBandParams{EqBandType::LowShelf, 200.f, 6.f, 0.7f, true};
    Configure(bus, p);
    Run(bus, Sine(4096, 0.3f, 300.f));
    Configure(bus, Plain());
    Run(bus, Sine(4096, 0.3f, 300.f));  // let ramps and EQ drain settle
    const auto in = Sine(2048, 0.3f, 300.f, false);
    CHECK(Run(bus, in) == in);
}

void TestDitherOnlyForIntegerDelivery() {
    DspBus bus;
    DspParams p = Plain();
    p.ditherOn = true;
    p.outputBitDepth = 16;
    Configure(bus, p);
    CHECK(bus.IsUnity());  // float delivery: no dither, so still unity
    bus.SetDeliveredIntegerBits(16);  // stream reopened as I16; no new DSP snapshot
    bus.SourceFramesFor(0);
    CHECK(!bus.IsUnity());
    const auto out = Run(bus, Sine(4096, 0.3f, 300.f));
    for (float s : out) {
        const float q = s * 32768.f;
        CHECK(q == std::floor(q));  // quantized to 16-bit levels
    }
}

/** Runs [in] through [bus] after a mid-stream event at block [atBlock]. */
template <typename Event>
std::vector<float> RunWithEvent(DspBus& bus, const std::vector<float>& in, int atBlock, Event event) {
    std::vector<float> out(in.size(), 0.f);
    const int frames = static_cast<int>(in.size() / 2);
    for (int off = 0, block = 0; off < frames; off += kBlock, ++block) {
        if (block == atBlock) event();
        const int n = std::min(kBlock, frames - off);
        bus.SourceFramesFor(n);
        bus.Process(in.data() + off * 2, n, out.data() + off * 2, n, 2);
    }
    return out;
}

DspParams WithEq() {
    DspParams p = Plain();
    p.eqEnabled = true;
    p.eqBandCount = 1;
    p.eqBands[0] = EqBandParams{EqBandType::LowShelf, 80.f, 9.f, 0.7f, true};
    return p;
}

// §8.10: a user jump keeps EQ state (identical output to no jump); Stop clears it.
void TestDiscontinuityKeepsEqStopClearsIt() {
    const auto in = Sine(8192, 0.3f, 60.f);
    DspBus ref, jump, stop;
    for (DspBus* b : {&ref, &jump, &stop}) b->Configure(WithEq());
    const auto a = RunWithEvent(ref, in, 8, [] {});
    const auto b = RunWithEvent(jump, in, 8, [&] { jump.RequestDiscontinuity(); });
    const auto c = RunWithEvent(stop, in, 8, [&] { stop.RequestStop(); });
    CHECK(a == b);
    int differing = 0;
    for (size_t i = 0; i < a.size(); ++i) differing += a[i] != c[i];
    CHECK(differing > 0);
}

// §8.1 dual front end: each song keeps its own trim/RG; promotion hands over.
void TestDualFrontEndsKeepPerSongGain() {
    DspBus bus;
    DspParams cur = Plain();
    cur.trimDb = -6.0206f;
    bus.Configure(cur);
    DspParams nxt = Plain();
    nxt.trimDb = 0.f;
    nxt.stretch.tempoRatio = 0.5f;
    bus.ConfigureNext(nxt);
    const int src = bus.SourceFramesFor(kBlock);
    CHECK(src == kBlock);
    CHECK(bus.NextConfigured());
    const int srcB = bus.SourceFramesForNext(kBlock);
    CHECK(srcB == kBlock / 2);  // front B at its own tempo
    std::vector<float> in(static_cast<size_t>(kBlock) * 2, 0.5f), a(in.size()), b(in.size());
    for (int i = 0; i < 5; ++i) bus.ProcessFront(0, in.data(), kBlock, a.data(), kBlock, 2);  // 20 ms ramp
    bus.ProcessFront(1, in.data(), srcB, b.data(), kBlock, 2);
    CHECK_NEAR(a[100], 0.25, 1e-6);
    CHECK_NEAR(bus.FrontGain(1), 1.0, 1e-6);
    CHECK_NEAR(bus.FrontGain(0), 0.5, 1e-6);
    bus.PromoteNext(/*crossfade=*/true, 0);
    CHECK_NEAR(bus.FrontGain(0), 1.0, 1e-6);
    CHECK(bus.StretchActive());
    CHECK(!bus.NextConfigured());
}

// R8.3-02: a gapless promotion steps the gain exactly at the boundary frame.
void TestGaplessStepAtSplitFrame() {
    DspBus bus;
    bus.Configure(Plain());
    DspParams nxt = Plain();
    nxt.trimDb = -6.0206f;
    bus.ConfigureNext(nxt);
    std::vector<float> in(static_cast<size_t>(kBlock) * 2, 0.5f), out(in.size());
    bus.SourceFramesFor(kBlock);
    bus.Process(in.data(), kBlock, out.data(), kBlock, 2);
    bus.PromoteNext(/*crossfade=*/false, 100);
    bus.SourceFramesFor(kBlock);
    bus.Process(in.data(), kBlock, out.data(), kBlock, 2);
    for (int i = 0; i < kBlock; ++i) {
        const float want = i < 100 ? 0.5f : 0.25f;
        CHECK_NEAR(out[static_cast<size_t>(i) * 2], want, 1e-6);
    }
}

// Without ConfigureNext front B inherits the current song; CancelNext forgets it.
void TestNextInheritsAndCancel() {
    DspBus bus;
    DspParams cur = Plain();
    cur.trimDb = -6.0206f;
    bus.Configure(cur);
    bus.SourceFramesFor(kBlock);
    bus.SourceFramesForNext(kBlock);
    CHECK_NEAR(bus.FrontGain(1), 0.5, 1e-6);
    DspParams nxt = Plain();
    bus.ConfigureNext(nxt);
    bus.SourceFramesFor(kBlock);
    CHECK(bus.NextConfigured());
    bus.CancelNext();
    bus.SourceFramesFor(kBlock);
    CHECK(!bus.NextConfigured());
    bus.PromoteNext(false, 0);  // nothing configured: the current gain stays
    CHECK_NEAR(bus.FrontGain(0), 0.5, 1e-6);

    // Hard skip right after ConfigureNext, with no callback in between (paused):
    // promotion consumes the pending parameters and steps to them.
    DspParams skipTo = Plain();
    skipTo.trimDb = 0.f;
    bus.ConfigureNext(skipTo);
    bus.PromoteNext(false, 0);
    CHECK_NEAR(bus.FrontGain(0), 1.0, 1e-6);
    CHECK(!bus.NextConfigured());
    bus.SourceFramesFor(kBlock);  // no stale "next" lands afterwards
    CHECK(!bus.NextConfigured());
}

// ConfigureNext then CancelNext before any buffer boundary (paused, or a fast queue
// edit): the cancel wins; the dropped song's trim must not step in at a later join.
// Cancel then ConfigureNext keeps the new parameters.
void TestCancelOvertakesPendingConfigureNext() {
    DspBus bus;
    bus.Configure(Plain());
    bus.SourceFramesFor(kBlock);
    DspParams dropped = Plain();
    dropped.trimDb = -6.0206f;
    bus.ConfigureNext(dropped);
    bus.CancelNext();
    bus.SourceFramesFor(kBlock);
    CHECK(!bus.NextConfigured());
    bus.PromoteNext(false, 0);
    CHECK_NEAR(bus.FrontGain(0), 1.0, 1e-6);

    bus.CancelNext();
    DspParams kept = Plain();
    kept.trimDb = -6.0206f;
    bus.ConfigureNext(kept);
    bus.SourceFramesFor(kBlock);
    CHECK(bus.NextConfigured());
    CHECK_NEAR(bus.FrontGain(1), 0.5, 1e-6);
}

/** §12 [R12-02]: centres above 0.45 × fs design exactly as 0.45 × fs; below it they are untouched. */
void TestEqCentreClampAt045() {
    for (double fs : {44100.0, 48000.0, 96000.0}) {
        EqBandParams p{EqBandType::Peak, 0.f, 6.f, 1.f, true};
        BiquadCoeffs atLimit, above, below, justBelow;
        p.freqHz = static_cast<float>(fs * kEqCentreClampRatio);
        BiquadCoeffs::Design(p, fs, &atLimit);
        p.freqHz = static_cast<float>(fs * 0.48);
        BiquadCoeffs::Design(p, fs, &above);
        CHECK_NEAR(above.b0, atLimit.b0, 1e-6);
        CHECK_NEAR(above.a1, atLimit.a1, 1e-6);
        p.freqHz = static_cast<float>(fs * 0.40);
        BiquadCoeffs::Design(p, fs, &below);
        p.freqHz = static_cast<float>(fs * 0.44);
        BiquadCoeffs::Design(p, fs, &justBelow);
        CHECK(std::fabs(below.a1 - justBelow.a1) > 1e-4);  // the clamp does not reach below 0.45
    }
    CHECK_NEAR(kEqCentreClampRatio, 0.45, 1e-12);
}

}  // namespace

int main() {
    TestEqCentreClampAt045();
    TestDiscontinuityKeepsEqStopClearsIt();
    TestDualFrontEndsKeepPerSongGain();
    TestGaplessStepAtSplitFrame();
    TestNextInheritsAndCancel();
    TestCancelOvertakesPendingConfigureNext();
    TestUnityIsBitExact();
    TestBalanceIsUnityAtCentreAndLinear();
    TestMonoKeepsCorrelatedLevel();
    TestIsolationRunsBeforeMono();
    TestClipProtectionOnlyClampsReplayGain();
    TestLimiterGuaranteesCeiling();
    TestLimiterNotSafetyClipDoesTheWork();
    TestLimiterTransparentBelowCeiling();
    TestEqStepIsSmoothed();
    TestUnrelatedChangeKeepsEqState();
    TestGainRampHasNoStep();
    TestStageReturnsToBitExactBypass();
    TestDitherOnlyForIntegerDelivery();
    std::printf("dsp bus checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
