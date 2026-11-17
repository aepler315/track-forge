// Gapless joins, rendered offline (R21.3-01):
//  - R8.3-05: an incoming lane that is not ready at the join holds the clock
//    (silence inserted, position frozen, a join-underrun counted) instead of
//    emitting the outgoing buffer's remainder as silence while position advances.
//  - BN-082: the stems-mode gapless join is frame-exact (last decoded sample of
//    the longest stem lane), not detected from the ms position.
#include "trackforge_engine.h"
#include "realtime_handoff.h"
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

constexpr int kRate = 48000;
constexpr int kChunk = 256;

void Wait(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

/** Non-zero ramp so any inserted or substituted silence is visible. */
int32_t Up(int64_t i) { return static_cast<int32_t>(1000 + i % 20000); }
int32_t Down(int64_t i) { return -Up(i); }

int Fixture(const char* path, int frames, int32_t (*gen)(int64_t)) {
    fixture::WavFormat fmt;
    fmt.rate = kRate;
    CHECK(fixture::WriteWav(path, fmt, frames, [gen](int64_t i, int) { return gen(i); }));
    return fixture::OpenRead(path);
}

int ConstantFixture(const char* path, int frames, int32_t value) {
    fixture::WavFormat fmt;
    fmt.rate = kRate;
    CHECK(fixture::WriteWav(path, fmt, frames, [value](int64_t, int) { return value; }));
    return fixture::OpenRead(path);
}

float E(int32_t v) { return static_cast<float>(v) / 32768.f; }

DspParams Plain() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    return p;
}

/**
 * One callback's worth through the offline harness. Nothing on the test thread
 * publishes between renders and no asynchronous housekeeping takes the gate
 * (BN-180), so every render must enter it: a 0 return would be a silent buffer
 * inserted into the sequence (a dropout), never something to retry or skip.
 */
std::vector<float> RenderChunk() {
    std::vector<float> out(static_cast<size_t>(kChunk) * 2, 0.f);
    const int rendered = Engine::Instance().RenderOffline(out.data(), kChunk);
    if (rendered != kChunk) std::fprintf(stderr, "render skipped: a publication held the gate\n");
    CHECK(rendered == kChunk);
    return out;
}

bool AllZero(const std::vector<float>& v) {
    for (float x : v) if (x != 0.f) return false;
    return true;
}

/**
 * Appends [count] callbacks that advanced the transport to [heard]. A callback
 * whose lane(s) had not refilled yet (host decode lagging the offline render, or
 * the incoming lane at a join) holds the clock and reports buffering (R8.3-05);
 * it must be all silence and is left out, since the contract is that held
 * silence is inserted, never substituted for audio. So the checks below do not
 * assume any lane is ready by a deadline (BN-180). Bounded at ~2 s.
 */
void AppendAdvancing(std::vector<float>& heard, int count) {
    auto& e = Engine::Instance();
    int held = 0;
    for (int done = 0, tries = 0; done < count && tries < 2000; ++tries) {
        const auto out = RenderChunk();
        if (e.IsBuffering()) {
            CHECK(AllZero(out));
            ++held;
            Wait(1);
            continue;
        }
        heard.insert(heard.end(), out.begin(), out.end());
        ++done;
    }
    if (held > 0) std::printf("  (%d held callbacks left out while a lane refilled)\n", held);
}

/**
 * Primary → next gapless join with the next lane stalled at the boundary. A has
 * 12345 frames, so the join falls 57 frames into the 49th buffer. That buffer is
 * held (all zero, nothing pulled, position frozen) until the lane recovers; then
 * A's 57-frame tail and B's head play in one buffer, sample-continuous.
 */
void PrimaryJoinHoldsClock() {
    auto& e = Engine::Instance();
    const int aFrames = 12345;
    const int a = Fixture("jh_a.wav", aFrames, Up);
    const int b = Fixture("jh_b.wav", kRate, Down);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "jh_a", 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(b, "jh_b", 1000, 0));
    Wait(150);
    e.StallNextLaneForTest(true);
    e.BeginTransition(0);

    std::vector<float> heard;
    const int fullBuffers = aFrames / kChunk;  // 48 buffers of A only
    AppendAdvancing(heard, fullBuffers);
    const int64_t posBefore = e.PositionMs();
    const int64_t joinBefore = callbackJoinUnderruns.load();
    bool heldSilent = true, frozen = true;
    for (int i = 0; i < 6; ++i) {
        heldSilent = heldSilent && AllZero(RenderChunk());
        frozen = frozen && e.PositionMs() == posBefore;
    }
    std::printf("join hold: pos %lld ms during hold, %lld join underruns, buffering %d\n",
                static_cast<long long>(posBefore), static_cast<long long>(callbackJoinUnderruns.load() - joinBefore),
                e.IsBuffering() ? 1 : 0);
    CHECK(posBefore == (static_cast<int64_t>(fullBuffers) * kChunk * 1000) / kRate);
    CHECK(heldSilent);
    CHECK(frozen);
    CHECK(callbackJoinUnderruns.load() - joinBefore == 6);
    CHECK(e.IsBuffering());
    CHECK(!e.TransitionComplete());
    CHECK(e.PreparedUri() == "jh_a");

    e.StallNextLaneForTest(false);  // takes mutex_ only, never the gate
    // BN-180: the maintenance thread retires A (~1 ms poll) without publishing on
    // the realtime gate; a publication there would make a callback just after the
    // join output silence. The snapshot is taken before the join renders, so the
    // retirement always falls inside the window however long the renders take
    // (nothing else publishes: renders and the test-thread waits never do).
    const int64_t publicationsAfterJoin = gatePublications.load();
    AppendAdvancing(heard, 16);
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "jh_b");
    CHECK(!e.IsBuffering());
    Wait(100);
    std::printf("join hold: %lld gate publications while A retired\n",
                static_cast<long long>(gatePublications.load() - publicationsAfterJoin));
    CHECK(gatePublications.load() == publicationsAfterJoin);
    const int total = static_cast<int>(heard.size() / 2);
    int bad = 0, firstBad = -1;
    for (int i = 0; i < total; ++i) {
        const float want = i < aFrames ? E(Up(i)) : E(Down(i - aFrames));
        if (heard[static_cast<size_t>(i) * 2] != want || heard[static_cast<size_t>(i) * 2 + 1] != want) {
            if (firstBad < 0) firstBad = i;
            ++bad;
        }
    }
    std::printf("join hold: %d of %d frames off the A|B sequence (first %d)\n", bad, total, firstBad);
    CHECK(bad == 0);
    // B's clock starts at its own zero after the join (nothing skipped while held).
    CHECK(e.PositionMs() == ((static_cast<int64_t>(total) - aFrames) * 1000) / kRate);
    e.ClearTransitionComplete();
    e.Release();
    ::close(a);
    ::close(b);
}

/**
 * BN-082: stems → stems gapless join at the last decoded sample of the longest
 * stem lane (12345 frames; 257 ms in the host duration would cut 9 frames).
 * Lane 2 is shorter (12000 frames) and pads with silence up to the join. The
 * incoming set is stalled at the boundary to exercise the stems-mode hold too.
 */
void StemJoinIsFrameExact() {
    auto& e = Engine::Instance();
    const int cur1 = Fixture("js_c1.wav", 12345, Up);
    const int cur2 = ConstantFixture("js_c2.wav", 12000, 1000);
    const int in1 = Fixture("js_n1.wav", kRate, Down);
    const int in2 = ConstantFixture("js_n2.wav", kRate, -1000);
    const int cur[] = {cur1, cur2};
    const int nxt[] = {in1, in2};
    const char* curUris[] = {"c1", "c2"};
    const char* nxtUris[] = {"n1", "n2"};
    const int64_t curDur[] = {257, 250};
    const int64_t nxtDur[] = {1000, 1000};
    DspConfigure(Plain());
    CHECK(e.PrepareStems(cur, curUris, curDur, 2, 0, "stems:cur"));
    e.Play();
    CHECK(e.PrepareIncomingStems(nxt, nxtUris, nxtDur, 2, 0, "stems:next"));
    Wait(150);
    e.BeginStemTransition(0);
    CHECK(!e.TransitionComplete());
    e.StallNextLaneForTest(true);

    std::vector<float> heard;
    AppendAdvancing(heard, 12345 / kChunk);
    const int64_t posBefore = e.PositionMs();
    const int64_t joinBefore = callbackJoinUnderruns.load();
    bool heldSilent = true, frozen = true;
    for (int i = 0; i < 3; ++i) {
        heldSilent = heldSilent && AllZero(RenderChunk());
        frozen = frozen && e.PositionMs() == posBefore;
    }
    CHECK(heldSilent);
    CHECK(frozen);
    CHECK(callbackJoinUnderruns.load() - joinBefore == 3);
    CHECK(!e.TransitionComplete());
    e.StallNextLaneForTest(false);
    AppendAdvancing(heard, 16);
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "stems:next");
    const int total = static_cast<int>(heard.size() / 2);
    int bad = 0, firstBad = -1;
    for (int i = 0; i < total; ++i) {
        float want;
        if (i < 12000) want = (0.f + E(Up(i))) + E(1000);
        else if (i < 12345) want = (0.f + E(Up(i))) + 0.f;
        else want = (0.f + E(Down(i - 12345))) + E(-1000);
        if (heard[static_cast<size_t>(i) * 2] != want) {
            if (firstBad < 0) firstBad = i;
            ++bad;
        }
    }
    std::printf("stem join: %d of %d frames off the exact sequence (first %d)\n", bad, total, firstBad);
    CHECK(bad == 0);
    e.ClearTransitionComplete();
    e.Release();
    for (int fd : {cur1, cur2, in1, in2}) ::close(fd);
}

/** A file → stems queue join (primary lane into an incoming stem set) is frame-exact too. */
void PrimaryToStemsJoin() {
    auto& e = Engine::Instance();
    const int a = Fixture("jp_a.wav", 9999, Up);
    const int in1 = Fixture("jp_n1.wav", kRate, Down);
    const int nxt[] = {in1};
    const char* nxtUris[] = {"n1"};
    const int64_t nxtDur[] = {1000};
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "jp_a", 208, 0));  // 9999 frames = 208.3 ms
    e.Play();
    CHECK(e.PrepareIncomingStems(nxt, nxtUris, nxtDur, 1, 0, "stems:next"));
    Wait(150);
    e.BeginStemTransition(0);
    std::vector<float> heard;
    AppendAdvancing(heard, 9999 / kChunk + 16);
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "stems:next");
    const int total = static_cast<int>(heard.size() / 2);
    int bad = 0;
    for (int i = 0; i < total; ++i) {
        const float want = i < 9999 ? E(Up(i)) : (0.f + E(Down(i - 9999)));
        if (heard[static_cast<size_t>(i) * 2] != want) ++bad;
    }
    std::printf("file to stems join: %d of %d frames off\n", bad, total);
    CHECK(bad == 0);
    e.ClearTransitionComplete();
    e.Release();
    ::close(a);
    ::close(in1);
}

/**
 * A stream rebuild stops the prepared next lane's worker. Arming the gapless join
 * afterwards restarts it, so the join is not held forever and the promoted lane
 * keeps decoding past its pre-filled ring (> 1.3 s at 48 kHz).
 */
void JoinAfterRebuildKeepsDecoding() {
    auto& e = Engine::Instance();
    const int aFrames = 14400;
    const int bFrames = kRate * 3;
    const int a = Fixture("jr_a.wav", aFrames, Up);
    const int b = Fixture("jr_b.wav", bFrames, Down);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "jr_a", 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(b, "jr_b", 3000, 0));
    Wait(150);
    e.RebuildStream(0, true, e.PositionMs());
    Wait(50);
    const int64_t joinBefore = callbackJoinUnderruns.load();
    e.BeginTransition(0);
    std::vector<float> heard;  // non-silent frames only (holds insert silence, never replace audio)
    const int want = aFrames + kRate * 2;
    for (int i = 0; i < 4000 && static_cast<int>(heard.size() / 2) < want; ++i) {
        const auto out = RenderChunk();
        for (int f = 0; f < kChunk; ++f) {
            if (out[static_cast<size_t>(f) * 2] != 0.f) {
                heard.push_back(out[static_cast<size_t>(f) * 2]);
                heard.push_back(out[static_cast<size_t>(f) * 2 + 1]);
            }
        }
        if (i % 8 == 0) Wait(2);  // let the decode workers keep up with the offline render
    }
    const int total = static_cast<int>(heard.size() / 2);
    int bad = 0;
    for (int i = 0; i < total; ++i) {
        const float w = i < aFrames ? E(Up(i)) : E(Down(i - aFrames));
        if (heard[static_cast<size_t>(i) * 2] != w) ++bad;
    }
    std::printf("join after rebuild: %d frames heard (want %d), %d off, %lld join holds\n", total, want, bad,
                static_cast<long long>(callbackJoinUnderruns.load() - joinBefore));
    CHECK(e.TransitionComplete());
    CHECK(total >= want);
    CHECK(bad == 0);
    CHECK(callbackJoinUnderruns.load() - joinBefore < 100);
    e.ClearTransitionComplete();
    e.Release();
    ::close(a);
    ::close(b);
}

}  // namespace

int main() {
    oboe::nativeRate = kRate;
    PrimaryJoinHoldsClock();
    JoinAfterRebuildKeepsDecoding();
    StemJoinIsFrameExact();
    PrimaryToStemsJoin();
    std::printf("gapless join checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
