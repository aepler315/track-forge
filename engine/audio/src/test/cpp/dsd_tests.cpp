// Host tests for DSD → PCM conditioning (§8.2 R8.2-03): rate, gain, passband,
// ultrasonic rejection and delay-compensated alignment.
#include "dsd_conditioner.h"

#include <cmath>
#include <cstdio>
#include <vector>

using namespace trackforge;

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)

std::vector<float> Tone(int rate, double hz, double seconds, float amp = 0.5f) {
    const size_t n = static_cast<size_t>(rate * seconds);
    std::vector<float> v(n * 2);
    for (size_t i = 0; i < n; ++i) {
        const float s = amp * static_cast<float>(std::sin(2.0 * 3.141592653589793 * hz * static_cast<double>(i) / rate));
        v[i * 2] = s;
        v[i * 2 + 1] = s;
    }
    return v;
}

/** RMS of the left channel over the middle half (skips edges). */
double MidRms(const std::vector<float>& v) {
    const size_t frames = v.size() / 2;
    double acc = 0.0;
    size_t count = 0;
    for (size_t i = frames / 4; i < frames * 3 / 4; ++i) {
        acc += static_cast<double>(v[i * 2]) * v[i * 2];
        ++count;
    }
    return std::sqrt(acc / static_cast<double>(count));
}

double Db(double ratio) { return 20.0 * std::log10(ratio); }

void TestRates() {
    CHECK(DsdConditioner::OutputRateFor(352800) == 176400);   // DSD64
    CHECK(DsdConditioner::OutputRateFor(705600) == 176400);   // DSD128
    CHECK(DsdConditioner::OutputRateFor(1411200) == 176400);  // DSD256
    CHECK(DsdConditioner::PassbandForEngineRate(48000) == 24000.0);
    CHECK(DsdConditioner::PassbandForEngineRate(96000) == 24000.0);
    CHECK(DsdConditioner::PassbandForEngineRate(192000) == 50000.0);
}

void TestGainPassbandAndRejection(double passband) {
    DsdConditioner c;
    CHECK(c.Configure(352800, passband));
    CHECK(c.OutputRate() == 176400 && c.Factor() == 2);
    const double inRms = MidRms(Tone(352800, 1000.0, 0.2));

    // In-band tone: exactly the fixed −6 dB, at half the frame count.
    std::vector<float> out;
    const auto pass = Tone(352800, 1000.0, 0.2);
    c.Process(pass.data(), pass.size() / 2, out);
    c.Flush(out);
    CHECK(out.size() / 2 == pass.size() / 2 / 2);
    CHECK(std::fabs(Db(MidRms(out) / inRms) - DsdConditioner::kGainDb) < 0.1);

    // Ultrasonic DSD noise region (well above the stopband edge) is rejected.
    c.Reset();
    out.clear();
    const double noiseHz = passband < 30000.0 ? 60000.0 : 110000.0;
    const auto noise = Tone(352800, noiseHz, 0.2);
    c.Process(noise.data(), noise.size() / 2, out);
    CHECK(Db(MidRms(out) / inRms) < -90.0);

    // Top of the passband is still essentially flat.
    c.Reset();
    out.clear();
    const auto edge = Tone(352800, passband * 0.9, 0.2);
    c.Process(edge.data(), edge.size() / 2, out);
    CHECK(std::fabs(Db(MidRms(out) / inRms) - DsdConditioner::kGainDb) < 0.5);
}

void TestDelayCompensatedAlignment() {
    // An impulse at input frame 2·k must come out at output frame k (no group delay).
    DsdConditioner c;
    CHECK(c.Configure(352800, 50000.0));
    std::vector<float> in(4000 * 2, 0.f);
    in[1000 * 2] = 1.f;
    in[1000 * 2 + 1] = 1.f;
    std::vector<float> out;
    c.Process(in.data(), 4000, out);
    c.Flush(out);
    size_t peak = 0;
    for (size_t i = 0; i < out.size() / 2; ++i) {
        if (std::fabs(out[i * 2]) > std::fabs(out[peak * 2])) peak = i;
    }
    CHECK(peak == 500);
}

}  // namespace

int main() {
    TestRates();
    TestGainPassbandAndRejection(24000.0);
    TestGainPassbandAndRejection(50000.0);
    TestDelayCompensatedAlignment();
    std::printf("dsd checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
