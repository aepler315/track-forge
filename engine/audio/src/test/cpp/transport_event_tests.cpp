// §8.3b engine → transport events (R8.3b-01..03, BN-231/BN-232), rendered offline (R21.3-01):
//  - two boundaries 100 ms apart are two TrackBoundary events, each at the exact engine
//    frame of the incoming item's first sample, in order, with the right item tokens
//    (R21.3-15 "two boundaries 100 ms apart → two item transitions");
//  - presentation timestamps map event frames through the stream timestamp (§8.3a), and
//    fall back to the buffer estimate without one;
//  - a mid-track decode error (R8.3b-05) hard-cuts to a pre-opened next item at the last
//    decoded sample and reports DecodeError then TrackBoundary; without a next item it
//    stops and reports DecodeError (the host advances);
//  - underrun/hold episodes, loop wraps, end of stream and discontinuities are reported
//    once each, never coalesced; a full ring drops (counted) instead of blocking;
//  - the render path never allocates while producing events.
#include "trackforge_engine.h"
#include "transport_events.h"
#include "realtime_handoff.h"
#include "wav_fixture.h"

#include <oboe/Oboe.h>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <new>
#include <thread>
#include <vector>

thread_local bool inRender = false;
std::atomic<int> renderAllocations{0};
void* operator new(std::size_t n) {
    if (inRender) ++renderAllocations;
    if (void* p = std::malloc(n)) return p;
    throw std::bad_alloc();
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }
void* operator new[](std::size_t n) { return ::operator new(n); }
void operator delete[](void* p) noexcept { std::free(p); }
void operator delete[](void* p, std::size_t) noexcept { std::free(p); }

using namespace trackforge;

static int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %d: %s\n", __LINE__, #x); ++failures; } } while (0)
#define CHECK_EQ(a, b) do { const long long va = (a), vb = (b); if (va != vb) { std::fprintf(stderr, "FAIL %d: %s=%lld vs %s=%lld\n", __LINE__, #a, va, #b, vb); ++failures; } } while (0)

namespace {

constexpr int kRate = 48000;
constexpr int kChunk = 256;

void Wait(int ms) { std::this_thread::sleep_for(std::chrono::milliseconds(ms)); }

int Fixture(const char* path, int frames, int32_t value) {
    fixture::WavFormat fmt;
    fmt.rate = kRate;
    CHECK(fixture::WriteWav(path, fmt, frames, [value](int64_t, int) { return value; }));
    return fixture::OpenRead(path);
}

/** A WAV whose header promises [declaredFrames] but whose data stops after [realFrames]. */
int TruncatedFixture(const char* path, int declaredFrames, int realFrames, int32_t value) {
    fixture::WavFormat fmt;
    fmt.rate = kRate;
    CHECK(fixture::WriteWav(path, fmt, declaredFrames, [value](int64_t, int) { return value; }));
    std::filesystem::resize_file(path, 44 + static_cast<uintmax_t>(realFrames) * 4u);
    return fixture::OpenRead(path);
}

DspParams Plain() {
    DspParams p;
    p.limiterOn = false;
    p.ditherOn = false;
    return p;
}

std::vector<TransportEvent> Drain() {
    std::vector<TransportEvent> all;
    TransportEvent buf[64];
    for (;;) {
        const int n = Engine::Instance().DrainTransportEvents(buf, 64);
        all.insert(all.end(), buf, buf + n);
        if (n < 64) break;
    }
    return all;
}

/** One chunk through the offline harness; true when it advanced the transport (not held). */
bool Render(std::vector<float>* out = nullptr) {
    std::vector<float> local;
    std::vector<float>& buf = out ? *out : local;
    buf.assign(static_cast<size_t>(kChunk) * 2, 0.f);
    inRender = true;
    const int rendered = Engine::Instance().RenderOffline(buf.data(), kChunk);
    inRender = false;
    CHECK(rendered == kChunk);
    return !Engine::Instance().IsBuffering();
}

const TransportEvent* Find(const std::vector<TransportEvent>& v, TransportEventType t, size_t from = 0) {
    for (size_t i = from; i < v.size(); ++i) if (v[i].type == static_cast<int32_t>(t)) return &v[i];
    return nullptr;
}

int Count(const std::vector<TransportEvent>& v, TransportEventType t) {
    int n = 0;
    for (const auto& e : v) n += e.type == static_cast<int32_t>(t);
    return n;
}

/**
 * R21.3-15: A (100 ms) → B (100 ms) → C, gapless. The host pre-opens C only after it has
 * drained B's boundary, as PlaybackController does. Each boundary is its own event at the
 * exact engine frame (held callbacks, which advance the stream but not the transport, are
 * accounted), so the two are exactly 4800 transport frames apart.
 */
void TwoBoundaries100msApart() {
    auto& e = Engine::Instance();
    oboe::timestampAvailable = false;
    Drain();
    const int a = Fixture("te_a.wav", 4800, 1000);
    const int b = Fixture("te_b.wav", 4800, 2000);
    const int c = Fixture("te_c.wav", 48000, 3000);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "te_a", 0, 0));
    const int64_t tokenA = e.CurrentItemToken();
    e.Play();
    CHECK(e.PrepareNextFd(b, "te_b", 0, 0));
    const int64_t tokenB = e.NextItemToken();
    CHECK(tokenB != 0 && tokenB != tokenA);
    e.BeginTransition(0);
    Wait(150);
    std::vector<TransportEvent> events = Drain();
    const TransportEvent* prep = Find(events, TransportEventType::Discontinuity);
    CHECK(prep != nullptr);
    if (prep == nullptr) return;
    CHECK_EQ(prep->token, tokenA);
    const int64_t base = prep->frame;  // engine frame when A was prepared; nothing rendered since

    int64_t tokenC = 0;
    int64_t audible = 0;                // transport (non-held) frames rendered
    int64_t boundaryAudible[2] = {-1, -1};
    int64_t boundaryFrame[2] = {-1, -1};
    int64_t chunkBase = base;
    int boundaries = 0;
    for (int i = 0; i < 4000 && boundaries < 2; ++i) {
        const bool advanced = Render();
        const std::vector<TransportEvent> got = Drain();
        for (const auto& ev : got) {
            if (ev.type != static_cast<int32_t>(TransportEventType::TrackBoundary)) continue;
            CHECK(ev.frame >= chunkBase && ev.frame <= chunkBase + kChunk);
            boundaryFrame[boundaries] = ev.frame;
            boundaryAudible[boundaries] = audible + (ev.frame - chunkBase);
            if (boundaries == 0) {
                CHECK_EQ(ev.token, tokenB);
                CHECK(e.TransitionComplete());
                e.ClearTransitionComplete();
                CHECK(e.PrepareNextFd(c, "te_c", 0, 0));
                tokenC = e.NextItemToken();
                e.BeginTransition(0);
            } else {
                CHECK_EQ(ev.token, tokenC);
            }
            ++boundaries;
        }
        events.insert(events.end(), got.begin(), got.end());
        if (advanced) audible += kChunk;
        else Wait(1);
        chunkBase += kChunk;
    }
    CHECK_EQ(boundaries, 2);
    CHECK_EQ(boundaryAudible[0], 4800);
    CHECK_EQ(boundaryAudible[1], 9600);
    CHECK(boundaryFrame[1] > boundaryFrame[0]);
    CHECK_EQ(Count(events, TransportEventType::EndOfStream), 0);
    for (size_t i = 1; i < events.size(); ++i) CHECK(events[i].seq > events[i - 1].seq);  // in order
    std::printf("two boundaries: frames %lld and %lld (base %lld), transport %lld / %lld\n",
                static_cast<long long>(boundaryFrame[0]), static_cast<long long>(boundaryFrame[1]),
                static_cast<long long>(base), static_cast<long long>(boundaryAudible[0]),
                static_cast<long long>(boundaryAudible[1]));
    e.Release();
}

/**
 * §8.3a / R8.3b-03: with a stream timestamp, an event's presentation time is the timestamp
 * moved by its frame distance at the stream rate; two boundaries 4800 frames apart are
 * exactly 100 ms apart in presentation time. Also the pure mapping and its fallback.
 */
void PresentationTimestamps() {
    // Pure mapping.
    CHECK_EQ(PresentationNs(1000 + 4800, 48000, true, 1000, 0, 5'000'000'000LL, 0, 0, 0), 5'100'000'000LL);
    CHECK_EQ(PresentationNs(1000 + 2400, 48000, true, 1000, 4800, 5'000'000'000LL, 0, 0, 0), 4'950'000'000LL);
    // An event from before this stream started cannot use its timestamp: buffer fallback.
    CHECK_EQ(PresentationNs(500, 48000, true, 1000, 0, 5'000'000'000LL, 960, 480, 7'000'000'000LL),
             7'000'000'000LL + (500 - 960 + 480) * 1'000'000'000LL / 48000);
    CHECK_EQ(PresentationNs(4800, 48000, false, 0, 0, 0, 4800, 960, 2'000'000'000LL), 2'020'000'000LL);

    auto& e = Engine::Instance();
    const int a = Fixture("tp_a.wav", 4800, 1000);
    const int b = Fixture("tp_b.wav", 4800, 2000);
    const int c = Fixture("tp_c.wav", 48000, 3000);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "tp_a", 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(b, "tp_b", 0, 0));
    e.BeginTransition(0);
    Wait(150);
    oboe::timestampAvailable = true;
    oboe::timestampFrame = 0;
    oboe::timestampNs = 9'000'000'000LL;
    std::vector<TransportEvent> boundaries;
    bool held = false;
    for (int i = 0; i < 4000 && boundaries.size() < 2; ++i) {
        if (!Render()) { held = true; Wait(1); }
        for (const auto& ev : Drain()) {
            if (ev.type != static_cast<int32_t>(TransportEventType::TrackBoundary)) continue;
            boundaries.push_back(ev);
            if (boundaries.size() == 1) {
                e.ClearTransitionComplete();
                CHECK(e.PrepareNextFd(c, "tp_c", 0, 0));
                e.BeginTransition(0);
            }
        }
    }
    CHECK(boundaries.size() == 2);
    if (boundaries.size() == 2) {
        const int64_t frames = boundaries[1].frame - boundaries[0].frame;
        CHECK_EQ(boundaries[1].presentationNs - boundaries[0].presentationNs, frames * 1'000'000'000LL / kRate);
        if (!held) CHECK_EQ(frames, 4800);
        CHECK(boundaries[0].presentationNs > 9'000'000'000LL);
    }
    oboe::timestampAvailable = false;
    e.Release();
}

/**
 * R8.3b-05 (BN-231), next item pre-opened but no transition armed: A's file breaks after
 * 9216 decodable frames (the WAV backend reads 1024-frame chunks; a broken chunk fails whole). Everything decodable plays, then the engine cuts to B at that
 * exact sample, reporting DecodeError(A, advanced) then TrackBoundary(B); no failure latch.
 */
void MidTrackDecodeErrorCutsToNext() {
    auto& e = Engine::Instance();
    Drain();
    const int a = TruncatedFixture("td_a.wav", 48000, 9216 + 500, 1000);
    const int b = Fixture("td_b.wav", 48000, 2000);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "td_a", 1000, 0));
    const int64_t tokenA = e.CurrentItemToken();
    e.Play();
    CHECK(e.PrepareNextFd(b, "td_b", 1000, 0));
    const int64_t tokenB = e.NextItemToken();
    Wait(150);
    std::vector<TransportEvent> events = Drain();
    const int64_t base = Find(events, TransportEventType::Discontinuity) ? Find(events, TransportEventType::Discontinuity)->frame : 0;
    int64_t audible = 0, chunkBase = base, cutAudible = -1;
    std::vector<float> heard;
    std::vector<float> out;
    for (int i = 0; i < 4000 && cutAudible < 0; ++i) {
        const bool advanced = Render(&out);
        for (const auto& ev : Drain()) {
            events.push_back(ev);
            if (ev.type == static_cast<int32_t>(TransportEventType::TrackBoundary)) cutAudible = audible + (ev.frame - chunkBase);
        }
        if (advanced) {
            audible += kChunk;
            heard.insert(heard.end(), out.begin(), out.end());
        } else {
            Wait(1);
        }
        chunkBase += kChunk;
    }
    for (int i = 0, got = 0; i < 2000 && got < 2; ++i) {  // B's head
        if (Render(&out)) {
            heard.insert(heard.end(), out.begin(), out.end());
            ++got;
        } else {
            Wait(1);
        }
    }
    for (const auto& ev : Drain()) events.push_back(ev);
    const TransportEvent* err = Find(events, TransportEventType::DecodeError);
    const TransportEvent* boundary = Find(events, TransportEventType::TrackBoundary);
    CHECK(err != nullptr && boundary != nullptr);
    if (err && boundary) {
        CHECK_EQ(err->token, tokenA);
        CHECK_EQ(err->arg0, 2);
        CHECK_EQ(err->arg2, 1);           // the engine advanced itself
        CHECK(err->seq < boundary->seq);  // error first, then the boundary
        CHECK_EQ(boundary->token, tokenB);
    }
    CHECK_EQ(cutAudible, 9216);  // at the last decoded sample
    CHECK(e.FailureCode() == 0);
    CHECK(e.PreparedUri() == "td_b");
    CHECK(e.IsPlaying());
    // A's last sample, then B's first, inside the same buffer: no gap.
    CHECK(heard.size() >= 9217 * 2);
    if (heard.size() >= 9217 * 2) {
        CHECK(heard[9215 * 2] == 1000.f / 32768.f);
        CHECK(heard[9216 * 2] == 2000.f / 32768.f);
    }
    e.Release();
}

/** Without a next item: everything decodable plays, then stop, latch failure 2, report. */
void MidTrackDecodeErrorWithoutNextReports() {
    auto& e = Engine::Instance();
    Drain();
    const int a = TruncatedFixture("tn_a.wav", 48000, 6144 + 300, 1000);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "tn_a", 1000, 0));
    const int64_t tokenA = e.CurrentItemToken();
    e.Play();
    Wait(100);
    std::vector<TransportEvent> events;
    for (int i = 0; i < 4000 && e.IsPlaying(); ++i) {
        if (!Render()) Wait(1);
        for (const auto& ev : Drain()) events.push_back(ev);
    }
    for (int i = 0; i < 4; ++i) {  // stopped: no further reports
        Render();
        for (const auto& ev : Drain()) events.push_back(ev);
    }
    CHECK(!e.IsPlaying());
    CHECK(e.FailureCode() == 2);
    CHECK_EQ(Count(events, TransportEventType::DecodeError), 1);
    CHECK_EQ(Count(events, TransportEventType::EndOfStream), 0);
    const TransportEvent* err = Find(events, TransportEventType::DecodeError);
    if (err) {
        CHECK_EQ(err->token, tokenA);
        CHECK_EQ(err->arg2, 0);
        CHECK(err->arg1 >= 125);  // reported at the source position it reached (6144 frames = 128 ms)
    }
    e.Release();
}

/** R8.3-05 hold at a stalled gapless join: one start event, one end event with its length. */
void UnderrunEpisodeReportedOnce() {
    auto& e = Engine::Instance();
    Drain();
    const int a = Fixture("tu_a.wav", 4800, 1000);
    const int b = Fixture("tu_b.wav", 48000, 2000);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "tu_a", 0, 0));
    e.Play();
    CHECK(e.PrepareNextFd(b, "tu_b", 1000, 0));
    Wait(150);
    e.StallNextLaneForTest(true);
    e.BeginTransition(0);
    // A's 4800 frames play out (any start-up lane-0 holds are not counted: they are a separate
    // episode, filtered below), then the join holds while B is stalled.
    int64_t audible = 0;
    int held = 0;
    for (int i = 0; i < 4000 && held < 20; ++i) {
        if (Render()) audible += kChunk;
        else if (audible >= 4800 - kChunk) ++held;
        else Wait(1);
    }
    e.StallNextLaneForTest(false);
    for (int i = 0; i < 2000; ++i) {
        if (Render()) break;
        ++held;
        Wait(1);
    }
    for (int i = 0; i < 4; ++i) Render();
    const std::vector<TransportEvent> events = Drain();
    std::vector<const TransportEvent*> underruns;
    for (const auto& ev : events) {
        if (ev.type == static_cast<int32_t>(TransportEventType::Underrun) && ev.arg0 == -1) underruns.push_back(&ev);
    }
    CHECK(held > 0);
    CHECK_EQ(static_cast<long long>(underruns.size()), 2);
    if (underruns.size() == 2) {
        CHECK_EQ(underruns[0]->arg0, -1);  // hold at a gapless join
        CHECK_EQ(underruns[0]->arg1, 0);   // episode start
        CHECK_EQ(underruns[1]->arg1, static_cast<long long>(held) * kChunk);
        CHECK_EQ(underruns[1]->frame - underruns[0]->frame, static_cast<long long>(held) * kChunk);
    }
    CHECK_EQ(Count(events, TransportEventType::TrackBoundary), 1);
    e.Release();
}

/** Loop wraps (each its own event, count carried), seek discontinuity, natural end of stream. */
void LoopSeekAndEnd() {
    auto& e = Engine::Instance();
    Drain();
    const int a = Fixture("tl_a.wav", 9600, 1000);
    DspConfigure(Plain());
    CHECK(e.PrepareFd(a, "tl_a", 200, 0));
    const int64_t token = e.CurrentItemToken();
    e.Play();
    Wait(100);
    e.SetLoop(20, 60);
    for (int i = 0; i < 2000 && e.LoopWrapCount() < 3; ++i) if (!Render()) Wait(1);
    e.ClearLoop();
    e.Seek(150);
    Wait(50);
    for (int i = 0; i < 4000 && e.IsPlaying(); ++i) if (!Render()) Wait(1);
    const std::vector<TransportEvent> events = Drain();
    CHECK(Count(events, TransportEventType::LoopWrap) >= 3);
    int64_t expected = 1;
    for (const auto& ev : events) {
        if (ev.type != static_cast<int32_t>(TransportEventType::LoopWrap)) continue;
        CHECK_EQ(ev.arg0, expected);  // never coalesced: one event per wrap
        CHECK_EQ(ev.token, token);
        ++expected;
    }
    bool sawSeek = false;
    for (const auto& ev : events) {
        if (ev.type == static_cast<int32_t>(TransportEventType::Discontinuity) && ev.arg1 == 1) {
            sawSeek = true;
            CHECK_EQ(ev.arg0, 150);
        }
    }
    CHECK(sawSeek);
    CHECK_EQ(Count(events, TransportEventType::EndOfStream), 1);
    const TransportEvent* end = Find(events, TransportEventType::EndOfStream);
    if (end) CHECK_EQ(end->token, token);
    e.Release();
}

/** The ring is fixed-size: a full ring drops and counts, FIFO order otherwise. */
void RingDropsWhenFull() {
    TransportEventRing<8> ring;
    for (int i = 0; i < 10; ++i) {
        TransportEvent ev;
        ev.seq = i;
        const bool pushed = ring.Push(ev);
        CHECK(pushed == (i < 8));
    }
    CHECK_EQ(static_cast<long long>(ring.Dropped()), 2);
    TransportEvent ev;
    for (int i = 0; i < 8; ++i) {
        CHECK(ring.Pop(&ev));
        CHECK_EQ(ev.seq, i);
    }
    CHECK(!ring.Pop(&ev));
}

}  // namespace

int main() {
    oboe::nativeRate = kRate;
    RingDropsWhenFull();
    TwoBoundaries100msApart();
    PresentationTimestamps();
    MidTrackDecodeErrorCutsToNext();
    MidTrackDecodeErrorWithoutNextReports();
    UnderrunEpisodeReportedOnce();
    LoopSeekAndEnd();
    CHECK_EQ(renderAllocations.load(), 0);  // R8.3 realtime: the render path never allocates
    CHECK_EQ(static_cast<long long>(Engine::Instance().DroppedTransportEvents()), 0);
    std::printf("transport event checks: failures=%d (render allocations %d)\n", failures, renderAllocations.load());
    return failures ? 1 : 0;
}
