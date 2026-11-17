// §21.4 M1 format-matrix gapless acceptance, host side (R21.3-05), through the
// offline render harness. Small generated fixtures cover every container/sample
// format the host decoder has (WAV PCM 16/24/32 and IEEE float), mono and
// stereo, at 44.1/48/96 kHz. Each sample encodes its own frame index, so the
// checks are exact: open + duration, sample-accurate seek, gapless continuity
// across three files and across three cue windows of one file (no silent run,
// no duplicated or dropped sample). A second pass applies full DSP plus an
// output profile and checks the joins stay continuous.
//
// Compressed formats (FLAC, ALAC, MP3, AAC, Vorbis, Opus, WavPack, APE, DSD,
// embedded cue) decode through FFmpeg, which the host build does not link; they
// belong to the instrumented run (docs/build-notes.md).
#include "trackforge_engine.h"
#include "wav_fixture.h"

#include <oboe/Oboe.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <vector>

using namespace trackforge;

static int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s [%s]\n", __LINE__, #x, g_case.c_str()); ++failures; } } while (0)
static std::string g_case;

namespace {

constexpr int kFrames = 30000;  // < 32767 so the index code fits every format

struct Format { const char* name; int bits; bool isFloat; };
const Format kFormats[] = {
    {"pcm16", 16, false}, {"pcm24", 24, false}, {"pcm32", 32, false}, {"float32", 32, true},
};

void Wait(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

/** ~3 s of 1 ms retries with nothing advancing: far above any refill or gate overlap (BN-165). */
constexpr int kMaxStalledRenders = 3000;

/** Integer sample for frame i: decodes to (i + 1) / K exactly (see Decode). */
int32_t IndexCode(const Format& f, int64_t i) {
    const int64_t v = i + 1;
    if (f.isFloat) return static_cast<int32_t>(v * 256);      // stored as v·256 / 2^24
    if (f.bits == 16) return static_cast<int32_t>(v);
    if (f.bits == 24) return static_cast<int32_t>(v * 256);
    return static_cast<int32_t>(v * 65536);
}

/** Frame index carried by an output sample, or −1 for silence. */
int Decode(const Format& f, float s) {
    const double k = f.isFloat ? 65536.0 : 32768.0;
    return static_cast<int>(std::lround(s * k)) - 1;
}

std::string WriteRange(const Format& f, int channels, int rate, int64_t first, int64_t count, const char* tag) {
    char path[96];
    std::snprintf(path, sizeof path, "fm_%s_%d_%d_%s.wav", f.name, channels, rate, tag);
    fixture::WavFormat fmt;
    fmt.bits = f.bits;
    fmt.isFloat = f.isFloat;
    fmt.channels = channels;
    fmt.rate = rate;
    CHECK(fixture::WriteWav(path, fmt, count, [&](int64_t i, int) { return IndexCode(f, first + i); }));
    return path;
}

DspParams Unity() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    return p;
}

/**
 * Renders until [done] or [maxFrames]; chunks rendered while a lane was still
 * refilling (host decode can lag an offline render) are discarded, since the
 * engine holds the clock and emits silence then (R8.3-05). A render that returns
 * 0 found a control publication holding the gate and output silence. BN-160
 * retried that (the maintenance thread retiring the previous lane right after a
 * join held the gate); retirement no longer publishes (BN-180) and nothing on
 * this thread publishes between renders, so a 0 is now a failure: the
 * production callback would play that silent buffer at the join.
 */
template <typename Done, typename OnChunk>
std::vector<float> RenderUntil(int maxFrames, Done done, OnChunk onChunk) {
    auto& e = Engine::Instance();
    std::vector<float> out;
    std::vector<float> chunk(512);
    int guard = 0;
    int stalled = 0;  // consecutive renders held at the clock (R8.3-05)
    while (static_cast<int>(out.size() / 2) < maxFrames && guard++ < 20000) {
        const int rendered = e.RenderOffline(chunk.data(), 256);
        if (rendered == 0) {
            std::fprintf(stderr, "FAIL: render skipped by a gate publication (%s)\n", g_case.c_str());
            ++failures;
            break;
        }
        if (e.IsBuffering()) {
            // Retries are bounded: an R8.3-05 clock hold that never frees is a real
            // stall and must fail the case, not be skipped until the outer guard runs out.
            if (++stalled > kMaxStalledRenders) {
                std::fprintf(stderr, "FAIL: render stalled for %d consecutive retries (%s, rendered=%d buffering=%d)\n",
                             stalled, g_case.c_str(), rendered, e.IsBuffering() ? 1 : 0);
                ++failures;
                break;
            }
            Wait(1);
            continue;
        }
        stalled = 0;
        out.insert(out.end(), chunk.begin(), chunk.end());
        onChunk();
        if (done()) break;
    }
    return out;
}

/** Non-silent decoded indexes must run first, first+1, … with no silence inside. */
void CheckContinuous(const Format& f, const std::vector<float>& out, int first, int last, const char* what) {
    int expect = first, silentInside = 0, wrong = 0, firstWrong = -1;
    bool started = false;
    for (size_t i = 0; i + 1 < out.size(); i += 2) {
        const int idx = Decode(f, out[i]);
        const int idxR = Decode(f, out[i + 1]);
        if (idx < 0) {
            if (started && expect <= last) ++silentInside;
            continue;
        }
        started = true;
        if (expect > last) { ++wrong; continue; }  // anything after the end is a duplicate
        if (idx != expect || idxR != idx) {
            if (firstWrong < 0) {
                firstWrong = expect;
                if (std::getenv("TF_FM_DEBUG")) {
                    for (size_t j = (i >= 40 ? i - 40 : 0); j < i + 40 && j < out.size(); j += 2)
                        std::fprintf(stderr, "    out[%zu] = %d\n", j / 2, Decode(f, out[j]));
                }
            }
            ++wrong;
            expect = idx + 1;
            continue;
        }
        ++expect;
    }
    if (wrong || silentInside || expect != last + 1) {
        std::fprintf(stderr, "  %s %s: reached %d of %d, %d wrong (first near %d), %d silent inside\n",
                     g_case.c_str(), what, expect - 1, last, wrong, firstWrong, silentInside);
    }
    CHECK(wrong == 0);
    CHECK(silentInside == 0);
    CHECK(expect == last + 1);
}

void OpenAndSeek(const Format& f, int channels, int rate, const std::string& whole) {
    auto& e = Engine::Instance();
    DspConfigure(Unity());
    const int fd = fixture::OpenRead(whole.c_str());
    CHECK(e.PrepareFd(fd, whole.c_str(), 0, 0));
    ::close(fd);
    const int64_t wantMs = static_cast<int64_t>(kFrames) * 1000 / rate;
    CHECK(std::llabs(e.DurationMs() - wantMs) <= 1);
    e.Play();
    Wait(150);  // let a stream reopen for this rate settle before seeking
    const int64_t seekMs = 250;
    e.Seek(seekMs);
    Wait(40);
    const int64_t target = seekMs * rate / 1000;
    const auto out = RenderUntil(4096, [] { return false; }, [] {});
    // Skip the ≤5 ms seek ramp window (R21.3-02), then every frame is exact.
    const int skip = rate / 200;
    int bad = 0;
    for (int i = skip; i < static_cast<int>(out.size() / 2); ++i) {
        if (Decode(f, out[static_cast<size_t>(i) * 2]) != target + i) ++bad;
    }
    if (bad) std::fprintf(stderr, "  %s seek: first frame %d (want %lld)\n", g_case.c_str(), Decode(f, out[0]), static_cast<long long>(target));
    if (bad && std::getenv("TF_FM_DEBUG")) {
        for (int i = 0; i < 4096; i += 197) {
            std::fprintf(stderr, "    [%d] %.9f -> %d (want %lld)\n", i, out[static_cast<size_t>(i) * 2],
                         Decode(f, out[static_cast<size_t>(i) * 2]), static_cast<long long>(target + i));
        }
    }
    CHECK(bad == 0);
    CHECK(out.size() >= 2048 * 2);
    e.Release();
}

void GaplessThreeFiles(const Format& f, int channels, int rate) {
    auto& e = Engine::Instance();
    DspConfigure(Unity());
    const int third = kFrames / 3;
    const std::string a = WriteRange(f, channels, rate, 0, third, "a");
    const std::string b = WriteRange(f, channels, rate, third, third, "b");
    const std::string c = WriteRange(f, channels, rate, 2 * third, kFrames - 2 * third, "c");
    int fa = fixture::OpenRead(a.c_str()), fb = fixture::OpenRead(b.c_str()), fc = fixture::OpenRead(c.c_str());
    CHECK(e.PrepareFd(fa, a.c_str(), 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(fb, b.c_str(), 0, 0));
    e.BeginTransition(0);
    Wait(60);
    int stage = 0;
    const auto out = RenderUntil(kFrames + 4096, [&] { return stage == 2 && e.Ended(); }, [&] {
        if (!e.TransitionComplete()) return;
        e.ClearTransitionComplete();
        if (++stage == 1) {
            CHECK(e.PrepareNextFd(fc, c.c_str(), 0, 0));
            e.BeginTransition(0);
            Wait(120);  // prefetch lead: the host opens the next item well before the join
        }
    });
    CHECK(stage == 2);
    CheckContinuous(f, out, 0, kFrames - 1, "3-file gapless");
    e.Release();
    ::close(fa);
    ::close(fb);
    ::close(fc);
}

void GaplessCueWindows(const Format& f, int channels, int rate, const std::string& whole) {
    auto& e = Engine::Instance();
    DspConfigure(Unity());
    const int64_t t1 = 200, t2 = 400;  // cue INDEX points in ms
    int fd = fixture::OpenRead(whole.c_str());
    CHECK(e.PrepareFd(fd, "cue:1", 0, 0));
    // The host sets the window after prepare; by then the decode worker has
    // usually run past it. The engine must re-decode, never overlap the next cue.
    Wait(40);
    e.SetWindowEndMs(t1);
    e.Play();
    // Each cue track gets its own descriptor, as the host opens one per item
    // (dup()ed descriptors would share one file offset between decode workers).
    const int fd2 = fixture::OpenRead(whole.c_str());
    const int fd3 = fixture::OpenRead(whole.c_str());
    CHECK(e.PrepareNextFd(fd2, "cue:2", 0, t1));
    Wait(40);
    e.SetNextWindowEndMs(t2);
    e.BeginTransition(0);
    Wait(60);
    int stage = 0;
    const auto out = RenderUntil(kFrames + 4096, [&] { return stage == 2 && e.Ended(); }, [&] {
        if (!e.TransitionComplete()) return;
        e.ClearTransitionComplete();
        if (++stage == 1) {
            CHECK(e.PrepareNextFd(fd3, "cue:3", 0, t2));
            e.BeginTransition(0);
            Wait(120);  // prefetch lead: the host opens the next item well before the join
        }
    });
    CHECK(stage == 2);
    CheckContinuous(f, out, 0, kFrames - 1, "cue gapless");
    e.Release();
    ::close(fd);
    ::close(fd2);
    ::close(fd3);
}

/** Full DSP + output profile: the joins stay continuous (no gap, no click). */
void GaplessWithFullDsp(int rate) {
    auto& e = Engine::Instance();
    DspParams p;
    p.trimDb = -3.f;
    p.eqEnabled = true;
    p.eqBandCount = 2;
    p.eqBands[0] = EqBandParams{EqBandType::LowShelf, 120.f, 3.f, 0.7f, true};
    p.eqBands[1] = EqBandParams{EqBandType::Peak, 3000.f, -4.f, 1.2f, true};
    p.reverb.enabled = true;  // Room defaults
    p.limiterOn = true;
    p.ditherOn = true;
    p.balance = 0.2f;
    p.width = 1.2f;
    DspConfigure(p);
    fixture::WavFormat fmt;
    fmt.rate = rate;
    const int third = rate / 4;
    const double w = 2.0 * 3.14159265358979 * 440.0 / rate;
    std::string names[3];
    int fds[3];
    for (int k = 0; k < 3; ++k) {
        char path[64];
        std::snprintf(path, sizeof path, "fm_dsp_%d_%d.wav", rate, k);
        names[k] = path;
        CHECK(fixture::WriteWav(path, fmt, third, [&](int64_t i, int) {
            return static_cast<int32_t>(std::lround(16000.0 * std::sin(w * static_cast<double>(k * third + i))));
        }));
        fds[k] = fixture::OpenRead(path);
    }
    CHECK(e.PrepareFd(fds[0], names[0].c_str(), 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(fds[1], names[1].c_str(), 0, 0));
    e.BeginTransition(0);
    Wait(60);
    int stage = 0;
    const auto out = RenderUntil(3 * third, [&] { return stage == 2 && e.Ended(); }, [&] {
        if (!e.TransitionComplete()) return;
        e.ClearTransitionComplete();
        if (++stage == 1) {
            CHECK(e.PrepareNextFd(fds[2], names[2].c_str(), 0, 0));
            e.BeginTransition(0);
            Wait(120);  // prefetch lead: the host opens the next item well before the join
        }
    });
    CHECK(stage == 2);
    // No silent run and no first-difference spike anywhere after the fade-in.
    const int n = static_cast<int>(out.size() / 2);
    const int start = rate / 20;
    const int end = std::min(n, 3 * third) - rate / 100;
    double maxStep = 0;
    int zeroRun = 0, longestZero = 0;
    for (int i = start; i < end; ++i) {
        const float v = out[static_cast<size_t>(i) * 2];
        maxStep = std::max(maxStep, static_cast<double>(std::fabs(v - out[static_cast<size_t>(i - 1) * 2])));
        zeroRun = v == 0.f ? zeroRun + 1 : 0;
        longestZero = std::max(longestZero, zeroRun);
    }
    // A 440 Hz sine at ≤ ~0.7 FS moves at most 2π·440/fs·0.7 per sample; EQ, reverb
    // and width add little. A gap or overlap at a join would step by up to 2× peak.
    const double bound = 1.6 * w * 0.75;
    std::printf("full DSP %d Hz: max first difference %.4f (bound %.4f), longest zero run %d\n", rate, maxStep, bound, longestZero);
    CHECK(maxStep <= bound);
    CHECK(longestZero < 4);
    e.Release();
    for (int fd : fds) ::close(fd);
}

}  // namespace

int main() {
    int cases = 0;
    for (int rate : {44100, 48000, 96000}) {
        oboe::nativeRate = rate;
        for (const auto& f : kFormats) {
            for (int channels : {1, 2}) {
                char name[64];
                std::snprintf(name, sizeof name, "%s/%dch/%d", f.name, channels, rate);
                g_case = name;
                const std::string whole = WriteRange(f, channels, rate, 0, kFrames, "whole");
                OpenAndSeek(f, channels, rate, whole);
                GaplessThreeFiles(f, channels, rate);
                GaplessCueWindows(f, channels, rate, whole);
                ++cases;
            }
        }
        g_case = "full-dsp";
        GaplessWithFullDsp(rate);
    }
    std::printf("format matrix: %d format cases, failures=%d\n", cases, failures);
    return failures ? 1 : 0;
}
