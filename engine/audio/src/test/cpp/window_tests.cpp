// Play windows, rendered offline (R21.3-01):
//  - SetWindowEndMs re-decodes a lane only when it has not sounded yet (tracked
//    by the lane, not inferred from the transport's play state).
//  - §21.3 [R21.3-30] / BN-099: cue child N plays into child N+1 of the same
//    image sample-continuously, with exactly one auto transition and no stream
//    reopen.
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

constexpr int kChunk = 256;

void Wait(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

int32_t Up(int64_t i) { return static_cast<int32_t>(1000 + i % 20000); }
float E(int32_t v) { return static_cast<float>(v) / 32768.f; }

bool WriteRamp(const char* path, int rate, int frames) {
    fixture::WavFormat fmt;
    fmt.rate = rate;
    return fixture::WriteWav(path, fmt, frames, [](int64_t i, int c) { return c == 0 ? Up(i) : -Up(i); });
}

DspParams Plain() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    return p;
}

std::vector<float> Render(int frames) {
    std::vector<float> out(static_cast<size_t>(frames) * 2, 0.f);
    for (int off = 0; off < frames; off += kChunk) {
        const int n = std::min(kChunk, frames - off);
        // Every render must enter the gate: nothing publishes between renders and
        // retirement never takes it (BN-180), so 0 would be a silent buffer.
        CHECK(Engine::Instance().RenderOffline(out.data() + static_cast<size_t>(off) * 2, n) == n);
    }
    return out;
}

/** Source frame of [ms] exactly as DecodeLane::MsToSourceFrames rounds it. */
int64_t Frames(int64_t ms, int rate) { return (ms * rate + 500) / 1000; }

/**
 * A lane that has sounded is not re-decoded when its window end is set, even
 * while paused; one that has not sounded is, even when the transport already
 * plays (Play() before the first buffer).
 */
void WindowEndTracksHasSounded() {
    oboe::nativeRate = 48000;
    auto& e = Engine::Instance();
    CHECK(WriteRamp("win_a.wav", 48000, 48000 * 2));
    CHECK(WriteRamp("win_b.wav", 48000, 48000));
    const int a = fixture::OpenRead("win_a.wav");
    const int b = fixture::OpenRead("win_b.wav");
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "win_a", 2000, 0));
    e.Play();  // playing, but nothing has been pulled yet
    Wait(100);
    int64_t before = windowRedecodes.load();
    e.SetWindowEndMs(1500);
    CHECK(windowRedecodes.load() - before == 1);  // not sounded: re-decoded under the new end
    Wait(100);
    Render(4800);
    e.Pause();
    Wait(20);
    before = windowRedecodes.load();
    e.SetWindowEndMs(1800);  // paused mid-song: it has sounded
    CHECK(windowRedecodes.load() == before);
    e.Play();
    Wait(100);
    before = windowRedecodes.load();
    e.SetWindowEndMs(1900);  // playing and sounded
    CHECK(windowRedecodes.load() == before);

    // The prepared next lane has not sounded until the join or a crossfade starts it.
    CHECK(e.PrepareNextFd(b, "win_b", 1000, 0));
    before = windowRedecodes.load();
    e.SetNextWindowEndMs(800);
    CHECK(windowRedecodes.load() - before == 1);
    e.Release();
    ::close(a);
    ::close(b);
}

/**
 * Cue child N (500–1234 ms) into child N+1 (1234–2000 ms) of one 44.1 kHz image.
 * Each child is a lane over its own descriptor of the same file (as each
 * prepare opens its own SAF descriptor; dup'd descriptors would share one file
 * offset). The join must land on the very next image sample, with exactly one
 * transition, and the stream must not reopen.
 */
void CueChildrenAreSampleContinuous() {
    constexpr int kRate = 44100;
    oboe::nativeRate = kRate;
    auto& e = Engine::Instance();
    CHECK(WriteRamp("cue_image.wav", kRate, kRate * 3));
    const int child1 = fixture::OpenRead("cue_image.wav");
    const int child2 = fixture::OpenRead("cue_image.wav");
    DspConfigure(Plain());
    CHECK(e.PrepareFd(child1, "cue:1", 1234, 500));
    e.SetWindowEndMs(1234);
    e.Play();
    const int opensAfterStart = oboe::opens;
    CHECK(e.PrepareNextFd(child2, "cue:2", 2000, 1234));
    e.SetNextWindowEndMs(2000);
    Wait(200);
    e.BeginTransition(0);

    const int64_t start = Frames(500, kRate);
    const int64_t boundary = Frames(1234, kRate);
    const int64_t end = Frames(2000, kRate);
    const int child1Frames = static_cast<int>(boundary - start);
    const auto out = Render(child1Frames + 8192);
    int bad = 0, firstBad = -1;
    for (int i = 0; i < child1Frames + 8192; ++i) {
        const float l = out[static_cast<size_t>(i) * 2];
        const float r = out[static_cast<size_t>(i) * 2 + 1];
        if (l != E(Up(start + i)) || r != E(-Up(start + i))) {
            if (firstBad < 0) firstBad = i;
            ++bad;
        }
    }
    std::printf("cue N->N+1 @44.1k: boundary at image frame %lld, %d frames off the image (first %d)\n",
                static_cast<long long>(boundary), bad, firstBad);
    CHECK(bad == 0);
    CHECK(e.TransitionComplete());
    CHECK(e.PreparedUri() == "cue:2");
    e.ClearTransitionComplete();

    // Child N+1 plays out to its own window end: no second transition, no reopen.
    const int rest = static_cast<int>(end - boundary) - 8192;
    const auto tail = Render(rest + 4096);
    int tailBad = 0;
    for (int i = 0; i < rest; ++i) {
        if (tail[static_cast<size_t>(i) * 2] != E(Up(boundary + 8192 + i))) ++tailBad;
    }
    CHECK(tailBad == 0);
    CHECK(!e.TransitionComplete());
    CHECK(e.Ended());
    CHECK(oboe::opens == opensAfterStart);
    e.Release();
    ::close(child1);
    ::close(child2);
}

}  // namespace

int main() {
    WindowEndTracksHasSounded();
    CueChildrenAreSampleContinuous();
    std::printf("window checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
