// BN-216: Play on a stream that is already running is not an output failure.
// On the emulator, Play after the queue's last natural end hit AAudio's
// ERROR_INVALID_STATE (-895) from requestStart, latched failure 3 (OUTPUT_STREAM)
// and showed "Playback failed" instead of playing.
#include "trackforge_engine.h"
#include "wav_fixture.h"

#include <oboe/Oboe.h>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <thread>
#include <vector>

using namespace trackforge;

static int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s\n", __LINE__, #x); ++failures; } } while (0)

namespace {

void Wait(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

DspParams Plain() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    return p;
}

void Render(int frames) {
    std::vector<float> out(256 * 2);
    for (int off = 0; off < frames; off += 256) Engine::Instance().RenderOffline(out.data(), 256);
}

void PlayOnARunningStreamIsNotAFailure() {
    oboe::nativeRate = 48000;
    oboe::rejectRestart = true;  // real AAudio behaviour
    auto& e = Engine::Instance();
    fixture::WavFormat fmt;
    fmt.rate = 48000;
    CHECK(fixture::WriteWav("start_a.wav", fmt, 48000 / 4, [](int64_t i, int) { return static_cast<int32_t>(1000 + i % 1000); }));
    DspConfigure(Plain());
    const int fd = fixture::OpenRead("start_a.wav");
    CHECK(e.PrepareFd(fd, "start_a", 250, 0));
    e.Play();
    Wait(50);
    CHECK(e.FailureCode() == 0);
    CHECK(e.IsPlaying());

    // Natural end: the transport stops, the stream keeps running.
    for (int i = 0; i < 200 && !e.Ended(); ++i) {
        Render(4800);
        Wait(5);
    }
    CHECK(e.Ended());

    // Play again (restart from the top) while the stream is still started.
    e.Play();
    Wait(50);
    CHECK(e.FailureCode() == 0);
    CHECK(e.IsPlaying());

    // A start that genuinely fails is still reported.
    e.Pause();
    oboe::failStart = true;
    e.Play();
    CHECK(e.FailureCode() == 3);
    CHECK(!e.IsPlaying());
    oboe::failStart = false;
    oboe::rejectRestart = false;
    e.Release();
}

}  // namespace

int main() {
    PlayOnARunningStreamIsNotAFailure();
    if (failures) {
        std::fprintf(stderr, "start_state_tests: %d failure(s)\n", failures);
        return 1;
    }
    std::printf("start_state_tests: OK\n");
    return 0;
}
