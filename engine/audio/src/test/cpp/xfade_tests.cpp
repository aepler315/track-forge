// §8.1 dual front end (crossfade-dual-bus), §8.3 R8.3-02 gapless per-track step
// and §9 queue transitions into stem sets, rendered offline (R21.3-01).
#include "trackforge_engine.h"
#include "wav_fixture.h"

#include <oboe/Oboe.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <thread>
#include <vector>

using namespace trackforge;

static int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s\n", __LINE__, #x); ++failures; } } while (0)

namespace {

constexpr int kRate = 48000;
constexpr float kHalfDb = -6.0206f;  // trim → ×0.5

void Wait(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

/** Constant-level 16-bit stereo fixture: 8192 → 0.25 FS. */
int ConstantFixture(const char* path, int frames, int32_t value = 8192) {
    fixture::WavFormat fmt;
    fmt.rate = kRate;
    CHECK(fixture::WriteWav(path, fmt, frames, [value](int64_t, int) { return value; }));
    return fixture::OpenRead(path);
}

DspParams Plain(float trimDb = 0.f, float tempo = 1.f) {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    p.trimDb = trimDb;
    p.stretch.tempoRatio = tempo;
    return p;
}

std::vector<float> Render(int frames) {
    std::vector<float> out(static_cast<size_t>(frames) * 2, 0.f);
    for (int off = 0; off < frames; off += 256) {
        const int n = std::min(256, frames - off);
        // 0 = a control publication held the gate and nothing advanced: retry (BN-160).
        // Bounded (~2 s) so a gate that never frees fails the run instead of the ctest timeout.
        for (int tries = 0; Engine::Instance().RenderOffline(out.data() + static_cast<size_t>(off) * 2, n) == 0; ++tries) {
            if (tries > 2000) { std::fprintf(stderr, "FAIL: render gate held for 2 s\n"); std::exit(1); }
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
        }
    }
    return out;
}

bool Near(float a, float b, float tol = 2e-6f) { return std::fabs(a - b) <= tol; }

/**
 * A song crossfade runs each song through its own trim (A ×0.5, B ×1) and sums
 * them equal-power; the current graph is never overwritten by B's parameters.
 */
void CrossfadeKeepsPerSongGain() {
    auto& e = Engine::Instance();
    const int a = ConstantFixture("xf_a.wav", kRate * 2);
    const int b = ConstantFixture("xf_b.wav", kRate * 2);
    DspConfigure(Plain(kHalfDb));
    CHECK(e.PrepareFd(a, "xf_a", 2000, 0));
    e.Play();
    Wait(120);
    auto pre = Render(4800);
    CHECK(Near(pre[4799 * 2], 0.125f));

    CHECK(e.PrepareNextFd(b, "xf_b", 2000, 0));
    DspConfigureNext(Plain(0.f));
    Wait(120);
    const int fade = kRate / 10;  // 100 ms
    e.BeginTransition(100);
    auto xf = Render(fade + 2400);
    int bad = 0;
    for (int i = 0; i < fade; ++i) {
        const float t = static_cast<float>(i) / fade;
        const float want = 0.125f * std::cos(t * 1.5707963f) + 0.25f * std::sin(t * 1.5707963f);
        if (!Near(xf[static_cast<size_t>(i) * 2], want, 1e-5f)) ++bad;
    }
    std::printf("crossfade: %d frames off the per-song equal-power curve\n", bad);
    CHECK(bad == 0);
    CHECK(Near(xf[static_cast<size_t>(fade + 100) * 2], 0.25f));  // B at its own unity trim
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "xf_b");
    CHECK(DspBus::Instance().FrontGain(0) == 1.f);
    e.ClearTransitionComplete();
    e.Release();
    ::close(a);
    ::close(b);
}

/** Each front end pulls its song at its own tempo: B at 0.5× consumes half. */
void CrossfadeUsesEachSongsTempo() {
    auto& e = Engine::Instance();
    const int a = ConstantFixture("xt_a.wav", kRate * 2);
    const int b = ConstantFixture("xt_b.wav", kRate * 2);
    DspConfigure(Plain(0.f, 1.f));
    CHECK(e.PrepareFd(a, "xt_a", 2000, 0));
    e.Play();
    Wait(120);
    Render(2400);
    CHECK(e.PrepareNextFd(b, "xt_b", 2000, 0));
    DspConfigureNext(Plain(0.f, 0.5f));
    Wait(120);
    e.BeginTransition(200);
    Render(kRate / 5 + 256);  // 200 ms fade + a buffer
    CHECK(e.TransitionComplete());
    const int64_t pos = e.PositionMs();
    std::printf("crossfade into 0.5x: incoming position %lld ms after a 200 ms fade\n", static_cast<long long>(pos));
    CHECK(pos >= 90 && pos <= 115);
    CHECK(DspBus::Instance().StretchActive());  // B's tempo stays with B after promotion
    e.ClearTransitionComplete();
    e.Release();
    DspConfigure(Plain());
    ::close(a);
    ::close(b);
}

/** B faster than A (A 0.5×, B 2×): front B pulls 4× A's source frames per buffer. */
void CrossfadeIntoFasterSong() {
    auto& e = Engine::Instance();
    const int a = ConstantFixture("xq_a.wav", kRate * 2);
    const int b = ConstantFixture("xq_b.wav", kRate * 3);
    DspConfigure(Plain(0.f, 0.5f));
    CHECK(e.PrepareFd(a, "xq_a", 2000, 0));
    e.Play();
    Wait(120);
    Render(2400);
    CHECK(e.PrepareNextFd(b, "xq_b", 3000, 0));
    DspConfigureNext(Plain(0.f, 2.f));
    Wait(150);
    e.BeginTransition(200);
    const auto xf = Render(kRate / 5 + 256);
    CHECK(e.TransitionComplete());
    const int64_t pos = e.PositionMs();
    std::printf("crossfade into 2x: incoming position %lld ms after a 200 ms fade\n", static_cast<long long>(pos));
    CHECK(pos >= 370 && pos <= 440);
    bool finite = true;
    for (float v : xf) finite = finite && std::isfinite(v) && std::fabs(v) <= 1.f;
    CHECK(finite);
    e.ClearTransitionComplete();
    e.Release();
    DspConfigure(Plain());
    ::close(a);
    ::close(b);
}

/** R8.3-02: at a gapless join B's trim applies as a step exactly at the boundary sample. */
void GaplessStepsAtBoundary() {
    auto& e = Engine::Instance();
    const int aFrames = 12345;
    const int a = ConstantFixture("gl_a.wav", aFrames);
    const int b = ConstantFixture("gl_b.wav", kRate);
    DspConfigure(Plain(kHalfDb));
    CHECK(e.PrepareFd(a, "gl_a", 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(b, "gl_b", 1000, 0));
    DspConfigureNext(Plain(0.f));
    Wait(150);
    e.BeginTransition(0);
    const auto out = Render(aFrames + 4000);
    int quiet = 0, loud = 0, other = 0, firstLoud = -1;
    // The first 20 ms carry the ramp from the previous test's trim.
    for (int i = 1024; i < aFrames + 4000; ++i) {
        const float v = out[static_cast<size_t>(i) * 2];
        if (v == 0.125f) ++quiet;
        else if (v == 0.25f) { ++loud; if (firstLoud < 0) firstLoud = i; }
        else ++other;
    }
    std::printf("gapless: %d frames at A's trim, %d at B's, %d other, boundary at %d\n", quiet, loud, other, firstLoud);
    CHECK(other == 0);         // no ramp, no gap, no overlap
    CHECK(quiet == aFrames - 1024);  // every A frame at A's trim
    CHECK(firstLoud == aFrames);
    CHECK(e.TransitionComplete());
    e.ClearTransitionComplete();
    e.Release();
    DspConfigure(Plain());
    ::close(a);
    ::close(b);
}

/** Hard skip onto the prepared next song adopts its trim immediately. */
void HardSkipAdoptsNextParams() {
    auto& e = Engine::Instance();
    const int a = ConstantFixture("hs_a.wav", kRate);
    const int b = ConstantFixture("hs_b.wav", kRate);
    DspConfigure(Plain(0.f));
    CHECK(e.PrepareFd(a, "hs_a", 1000, 0));
    e.Play();
    CHECK(e.PrepareNextFd(b, "hs_b", 1000, 0));
    DspConfigureNext(Plain(kHalfDb));
    Wait(150);
    // No render between ConfigureNext and the skip: promotion drains the mailbox itself.
    CHECK(e.PromoteNextNow());
    const auto out = Render(2048);
    CHECK(Near(out[2000 * 2], 0.125f));
    e.ClearTransitionComplete();
    e.Release();
    DspConfigure(Plain());
    ::close(a);
    ::close(b);
}

/** §9: a queue transition into an incoming stem set raises TransitionComplete. */
void StemQueueTransitions() {
    auto& e = Engine::Instance();
    DspConfigure(Plain());
    const int s1 = ConstantFixture("st_1.wav", kRate * 2, 4096);
    const int s2 = ConstantFixture("st_2.wav", kRate * 2, 4096);
    const int n1 = ConstantFixture("st_n1.wav", kRate * 2, 4096);
    const int n2 = ConstantFixture("st_n2.wav", kRate * 2, 4096);
    const int cur[] = {s1, s2};
    const int nxt[] = {n1, n2};
    const char* curUris[] = {"c1", "c2"};
    const char* nxtUris[] = {"n1", "n2"};
    const int64_t durations[] = {2000, 2000};

    // Crossfade.
    CHECK(e.PrepareStems(cur, curUris, durations, 2, 0, "stems:cur"));
    e.Play();
    CHECK(e.PrepareIncomingStems(nxt, nxtUris, durations, 2, 0, "stems:next"));
    DspConfigureNext(Plain(kHalfDb));
    Wait(150);
    Render(1024);
    e.BeginStemTransition(50);
    const auto xf = Render(kRate / 20 + 1024);
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "stems:next");
    CHECK(e.StemCount() == 2);
    CHECK(Near(xf[static_cast<size_t>(kRate / 20 + 512) * 2], 0.125f));  // 2 × 0.125 × 0.5
    e.ClearTransitionComplete();

    // Gapless at the end of the current stem graph.
    const int g1 = ConstantFixture("st_g1.wav", kRate / 2, 4096);
    const int g2 = ConstantFixture("st_g2.wav", kRate / 2, 4096);
    const int gap[] = {g1, g2};
    const char* gapUris[] = {"g1", "g2"};
    const int64_t gapDur[] = {500, 500};
    CHECK(e.PrepareIncomingStems(gap, gapUris, gapDur, 2, 0, "stems:gapless"));
    e.BeginStemTransition(0);
    CHECK(!e.TransitionComplete());
    Wait(150);
    // Through the end of "stems:next"; let the decode workers keep up.
    for (int i = 0; i < 400 && !e.TransitionComplete(); ++i) {
        Render(4096);
        Wait(5);
    }
    std::printf("stem gapless: pos %lld dur %lld playing %d ended %d uri %s\n", (long long)e.PositionMs(),
                (long long)e.DurationMs(), e.IsPlaying() ? 1 : 0, e.Ended() ? 1 : 0, e.PreparedUri().c_str());
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "stems:gapless");
    CHECK(e.IsPlaying());

    // A variant swap still leaves the queue alone.
    e.ClearTransitionComplete();
    CHECK(e.PrepareIncomingStems(nxt, nxtUris, durations, 2, 0, "stems:variant"));
    Wait(100);
    e.BeginVariantSwap(10);
    Render(2048);
    CHECK(e.PreparedUri() == "stems:variant");
    CHECK(!e.TransitionComplete());
    e.Release();
    for (int fd : {s1, s2, n1, n2, g1, g2}) ::close(fd);
}

}  // namespace

int main() {
    oboe::nativeRate = kRate;
    CrossfadeKeepsPerSongGain();
    CrossfadeUsesEachSongsTempo();
    CrossfadeIntoFasterSong();
    GaplessStepsAtBoundary();
    HardSkipAdoptsNextParams();
    StemQueueTransitions();
    std::printf("dual front-end checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
