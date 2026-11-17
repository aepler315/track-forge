// §21.3 DSP null tests (R21.3-02) and limiter transparency (R21.3-03), rendered
// through the real engine callback path with Engine::RenderOffline (R21.3-01).
#include "trackforge_engine.h"
#include "wav_fixture.h"

#include <oboe/Oboe.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <thread>
#include <vector>

using namespace trackforge;

static int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s\n", __LINE__, #x); ++failures; } } while (0)

namespace {

uint32_t Hash(uint64_t x) {
    x += 0x9E3779B97F4A7C15ull;
    x = (x ^ (x >> 30)) * 0xBF58476D1CE4E5B9ull;
    x = (x ^ (x >> 27)) * 0x94D049BB133111EBull;
    return static_cast<uint32_t>(x ^ (x >> 31));
}

/** Full-scale extremes, random, silence, then a ramp: every integer code class. */
int32_t NullPattern(int64_t i, int c, int bits) {
    const int32_t maxV = (1 << (bits - 1)) - 1;
    const int32_t minV = -(1 << (bits - 1));
    const uint32_t range = 1u << bits;
    if (i < 64) return ((i + c) & 1) ? maxV : minV;
    if (i < 20000) return static_cast<int32_t>(Hash(static_cast<uint64_t>(i) * 2 + c) % range) + minV;
    if (i < 24000) return 0;
    return static_cast<int32_t>((static_cast<uint64_t>(i) * 37 + static_cast<uint64_t>(c) * 1000) % range) + minV;
}

DspParams UnityChain() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    return p;
}

std::vector<float> RenderTrack(const char* path, const char* uri, int64_t durationMs, int frames) {
    auto& e = Engine::Instance();
    std::vector<float> out(static_cast<size_t>(frames) * 2, 0.f);
    const int fd = fixture::OpenRead(path);
    CHECK(e.PrepareFd(fd, uri, durationMs, 0));
    ::close(fd);
    e.Play();
    std::this_thread::sleep_for(std::chrono::milliseconds(150));  // rings fill (≥500 ms target)
    for (int off = 0; off < frames; off += 512) {
        const int n = std::min(512, frames - off);
        CHECK(e.RenderOffline(out.data() + static_cast<size_t>(off) * 2, n) == n);
    }
    e.Release();
    return out;
}

/** Returns the mismatching sample count; prints the first mismatch. */
int CompareExact(const std::vector<float>& out, const fixture::WavFormat& fmt, int frames, int offset,
                 const std::function<int32_t(int64_t, int)>& gen, bool verbose = true) {
    int bad = 0;
    for (int i = 0; i + offset < frames; ++i) {
        for (int c = 0; c < 2; ++c) {
            const int srcCh = fmt.channels == 1 ? 0 : c;
            const float want = fixture::Expected(fmt, gen(i, srcCh));
            const float got = out[static_cast<size_t>(i + offset) * 2 + c];
            if (got != want) {
                if (bad == 0 && verbose) std::fprintf(stderr, "  first mismatch frame %d ch %d: got %.9g want %.9g\n", i, c, got, want);
                ++bad;
            }
        }
    }
    return bad;
}

void NullCase(int bits, int rate, int channels) {
    fixture::WavFormat fmt;
    fmt.bits = bits;
    fmt.rate = rate;
    fmt.channels = channels;
    const int64_t frames = rate;  // 1 s
    char path[64];
    std::snprintf(path, sizeof path, "null_%d_%d_%d.wav", bits, rate, channels);
    auto gen = [bits](int64_t i, int c) { return NullPattern(i, c, bits); };
    CHECK(fixture::WriteWav(path, fmt, frames, gen));

    oboe::nativeRate = rate;  // stream rate = source rate: soxr never instantiated
    DspConfigure(UnityChain());
    const int renderFrames = static_cast<int>(frames * 8 / 10);
    const auto out = RenderTrack(path, "null", 1000, renderFrames);
    CHECK(DspIsUnity());
    const int bad = CompareExact(out, fmt, renderFrames, 0, gen);
    std::printf("null %d-bit %d Hz %dch: %d mismatching samples of %d\n", bits, rate, channels, bad, renderFrames * 2);
    CHECK(bad == 0);

    // Negative control: one EQ band on must change the output.
    DspParams eq = UnityChain();
    eq.eqEnabled = true;
    eq.eqBandCount = 1;
    eq.eqBands[0] = EqBandParams{EqBandType::Peak, 1000.f, 6.f, 1.f, true};
    DspConfigure(eq);
    const auto shaped = RenderTrack(path, "null-eq", 1000, renderFrames);
    CHECK(!DspIsUnity());
    CHECK(CompareExact(shaped, fmt, renderFrames, 0, gen, false) > renderFrames / 2);
    DspConfigure(UnityChain());
    // Let the EQ band ramp back out before the next case.
    const auto settle = RenderTrack(path, "null-settle", 1000, 4096);
    (void)settle;
}

/** R21.3-03: limiter on, content ≤ −3 dBFS → bit-exact after lookahead compensation. */
void LimiterTransparency() {
    fixture::WavFormat fmt;
    fmt.bits = 16;
    fmt.rate = 48000;
    const int64_t frames = 48000;
    auto gen = [](int64_t i, int c) {
        const int32_t limit = 23197;  // 0.708 FS ≈ −3 dBFS
        return static_cast<int32_t>(Hash(static_cast<uint64_t>(i) * 2 + c) % (2u * limit + 1)) - limit;
    };
    CHECK(fixture::WriteWav("limiter_quiet.wav", fmt, frames, gen));
    oboe::nativeRate = 48000;
    DspParams p = UnityChain();
    p.limiterOn = true;
    DspConfigure(p);
    const int renderFrames = 38000;
    const auto out = RenderTrack("limiter_quiet.wav", "limiter", 1000, renderFrames);
    const int delay = DspBus::Instance().LimiterDelayFrames();
    CHECK(delay > 0);
    for (int i = 0; i < delay; ++i) CHECK(out[static_cast<size_t>(i) * 2] == 0.f);
    const int bad = CompareExact(out, fmt, renderFrames, delay, gen);
    std::printf("limiter transparency: delay %d frames, %d mismatching samples\n", delay, bad);
    CHECK(bad == 0);
    DspConfigure(UnityChain());
}

}  // namespace

int main() {
    NullCase(16, 48000, 2);
    NullCase(16, 44100, 2);
    NullCase(16, 48000, 1);
    NullCase(24, 48000, 2);
    NullCase(24, 96000, 2);
    LimiterTransparency();
    std::printf("null checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
