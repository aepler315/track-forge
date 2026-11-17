// Host tests for DecodeLane buffering (§8.3): the ring is sized from the engine
// rate and keeps ≥500 ms decoded at every supported rate.
#include "decode_lane.h"
#include "lane_resampler.h"

#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fcntl.h>
#include <string>
#include <thread>
#include <unistd.h>

#ifndef O_BINARY
#define O_BINARY 0
#endif

using namespace trackforge;

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)

/** 16-bit stereo PCM WAV of [seconds] at [rate], constant 0.25 amplitude. */
int WavFixture(const std::string& name, int rate, double seconds) {
    FILE* f = std::fopen(name.c_str(), "wb");
    const uint32_t frames = static_cast<uint32_t>(rate * seconds);
    const uint32_t bytes = frames * 4u;
    auto u16 = [&](uint16_t v) { std::fwrite(&v, 2, 1, f); };
    auto u32 = [&](uint32_t v) { std::fwrite(&v, 4, 1, f); };
    std::fwrite("RIFF", 4, 1, f); u32(bytes + 36); std::fwrite("WAVEfmt ", 8, 1, f);
    u32(16); u16(1); u16(2); u32(static_cast<uint32_t>(rate)); u32(static_cast<uint32_t>(rate) * 4u); u16(4); u16(16);
    std::fwrite("data", 4, 1, f); u32(bytes);
    const int16_t v = 8192;
    for (uint32_t i = 0; i < frames; ++i) { std::fwrite(&v, 2, 1, f); std::fwrite(&v, 2, 1, f); }
    std::fclose(f);
    return ::open(name.c_str(), O_RDONLY | O_BINARY);
}

/** Waits up to [budgetMs] for [lane] to buffer [frames]; returns elapsed ms or -1. */
long WaitBuffered(const DecodeLane& lane, size_t frames, int budgetMs) {
    const auto start = std::chrono::steady_clock::now();
    for (;;) {
        const long ms = static_cast<long>(std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - start).count());
        if (lane.BufferedFrames() >= frames) return ms;
        if (ms > budgetMs) return -1;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
}

// §8.6 [R8.6-08] (BN-267): fast/balanced/audiophile = soxr LQ (1) / HQ (20-bit, 4) / VHQ (28-bit, 6).
void TestSoxrRecipesFollowThePlan() {
    CHECK(LaneResampler::SoxrRecipe(LaneResampler::Quality::Fast) == 1ul);
    CHECK(LaneResampler::SoxrRecipe(LaneResampler::Quality::Balanced) == 4ul);
    CHECK(LaneResampler::SoxrRecipe(LaneResampler::Quality::Audiophile) == 6ul);
    // The logged label names the same recipe (BN-281: it still said QQ/MQ after BN-267).
    CHECK(std::string(LaneResampler::QualityName(LaneResampler::Quality::Fast)) == "fast/LQ");
    CHECK(std::string(LaneResampler::QualityName(LaneResampler::Quality::Balanced)) == "balanced/HQ");
    CHECK(std::string(LaneResampler::QualityName(LaneResampler::Quality::Audiophile)) == "audiophile/VHQ");
}

void TestRingSizingFormula() {
    CHECK(DecodeLane::RingSamplesFor(44100) == (1u << 17));
    CHECK(DecodeLane::RingSamplesFor(48000) == (1u << 17));
    CHECK(DecodeLane::RingSamplesFor(96000) == (1u << 18));
    CHECK(DecodeLane::RingSamplesFor(192000) == (1u << 19));
    for (int rate : {44100, 48000, 88200, 96000, 176400, 192000, 352800}) {
        // ≥ 500 ms must remain once the 25 % refill threshold is reached.
        const size_t cap = DecodeLane::RingSamplesFor(rate);
        CHECK(cap * 3u / 4u >= static_cast<size_t>(rate));  // samples: rate × 2 ch × 0.5 s
    }
}

void TestHighRateLanesFillAndHold(int rate) {
    DecodeLane lane;
    const std::string name = "ring_" + std::to_string(rate) + ".wav";
    CHECK(lane.Open(WavFixture(name, rate, 3.0), name.c_str(), 0, 0));
    CHECK(lane.RingCapacityFrames() * 3u / 4u >= static_cast<size_t>(rate) / 2u);
    lane.Start();
    const size_t halfSecond = static_cast<size_t>(rate) / 2u;
    // 200 ms target on device; the host budget is looser to absorb scheduler noise.
    const long readyMs = WaitBuffered(lane, halfSecond, 2000);
    std::printf("rate %d: %ld ms to buffer 500 ms (capacity %zu frames)\n", rate, readyMs, lane.RingCapacityFrames());
    CHECK(readyMs >= 0);
    CHECK(lane.Ready(4096));

    // Steady state: consume at real-time pace in callback-sized pulls for 1.5 s
    // and check the fill never drops below 500 ms.
    float buf[512 * 2];
    size_t minFill = SIZE_MAX;
    const auto start = std::chrono::steady_clock::now();
    int64_t pulled = 0;
    for (;;) {
        const double elapsed = std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
        if (elapsed > 1.5) break;
        while (pulled < static_cast<int64_t>(elapsed * rate)) {
            lane.PullInterleaved(buf, 512, 2);
            pulled += 512;
            minFill = std::min(minFill, lane.BufferedFrames());
        }
        if (std::getenv("TF_TRACE")) std::printf("  t=%.3f fill=%zu eos=%d\n", elapsed, lane.BufferedFrames(), lane.Eos() ? 1 : 0);
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    std::printf("rate %d: minimum steady fill %zu frames\n", rate, minFill);
    CHECK(minFill >= halfSecond);
    lane.Release();
}

void TestOutputRateChangeResizesRing() {
    DecodeLane lane;
    CHECK(lane.Open(WavFixture("ring_resize.wav", 44100, 3.0), "resize", 0, 0));
    const size_t before = lane.RingCapacityFrames();
    lane.SetOutputRate(192000);
    CHECK(lane.RingCapacityFrames() > before);
    CHECK(lane.RingCapacityFrames() * 3u / 4u >= 96000u);
    lane.Start();
    CHECK(WaitBuffered(lane, 96000, 3000) >= 0);
    lane.Release();
}

/** 48 kHz stereo 16-bit WAV whose sample i holds the value i (mod 30000) on both channels. */
int RampFixture(const std::string& name, int frames) {
    FILE* f = std::fopen(name.c_str(), "wb");
    const uint32_t bytes = static_cast<uint32_t>(frames) * 4u;
    auto u16 = [&](uint16_t v) { std::fwrite(&v, 2, 1, f); };
    auto u32 = [&](uint32_t v) { std::fwrite(&v, 4, 1, f); };
    std::fwrite("RIFF", 4, 1, f); u32(bytes + 36); std::fwrite("WAVEfmt ", 8, 1, f);
    u32(16); u16(1); u16(2); u32(48000); u32(192000); u16(4); u16(16);
    std::fwrite("data", 4, 1, f); u32(bytes);
    for (int i = 0; i < frames; ++i) {
        const int16_t v = static_cast<int16_t>(i % 30000);
        std::fwrite(&v, 2, 1, f);
        std::fwrite(&v, 2, 1, f);
    }
    std::fclose(f);
    return ::open(name.c_str(), O_RDONLY | O_BINARY);
}

float RampValue(int64_t frame) { return static_cast<float>(frame % 30000) / 32768.f; }

void TestSeekFrameIsSampleAccurate() {
    DecodeLane lane;
    CHECK(lane.Open(RampFixture("ramp_seek.wav", 48000), "ramp", 0, 0));
    lane.Start();
    for (int64_t target : {12345LL, 7LL, 29999LL, 47000LL}) {
        lane.SeekFrame(target);
        for (int i = 0; i < 2000 && !lane.Ready(16); ++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
        float buf[16 * 2];
        CHECK(lane.PullInterleaved(buf, 16, 2) == 16);
        CHECK(buf[0] == RampValue(target));
        CHECK(buf[15 * 2 + 1] == RampValue(target + 15));
    }
    // The ms API rounds to the nearest source frame.
    lane.Seek(500);  // 24000 frames at 48 kHz
    for (int i = 0; i < 2000 && !lane.Ready(4); ++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
    float buf[4 * 2];
    CHECK(lane.PullInterleaved(buf, 4, 2) == 4);
    CHECK(buf[0] == RampValue(24000));
    lane.Release();
}

void TestEndFrameStopsExactly() {
    DecodeLane lane;
    CHECK(lane.Open(RampFixture("ramp_end.wav", 48000), "ramp", 0, 0));
    lane.SetEndFrame(20001);
    lane.Start();
    int64_t total = 0;
    float last = -1.f;
    float buf[512 * 2];
    for (int i = 0; i < 4000 && !lane.Drained(); ++i) {
        const size_t got = lane.PullInterleaved(buf, 512, 2);
        if (got > 0) last = buf[(got - 1) * 2];
        total += static_cast<int64_t>(got);
        if (got == 0) std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    CHECK(lane.Drained());
    CHECK(total == 20001);
    CHECK(last == RampValue(20000));
    lane.Release();
}

}  // namespace

int main() {
    TestSeekFrameIsSampleAccurate();
    TestEndFrameStopsExactly();
    TestRingSizingFormula();
    TestSoxrRecipesFollowThePlan();
    for (int rate : {96000, 192000, 352800}) TestHighRateLanesFillAndHold(rate);
    TestOutputRateChangeResizesRing();
    std::printf("lane checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
