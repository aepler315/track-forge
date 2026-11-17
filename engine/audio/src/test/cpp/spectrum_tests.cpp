// Host tests for the §8.1 [R8.1-07] / §12 [R12-04] spectrum tap (BN-213): the realtime write is
// allocation-free and off until enabled, the tap point is after EQ and before the limiter, the
// reader rejects nothing it should keep, and the FFT reads a sine at the right level and band.
#include "dsp_bus.h"
#include "spectrum_tap.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <new>
#include <thread>
#include <vector>

using namespace trackforge;

static thread_local bool countAllocations = false;
static std::atomic<int> allocations{0};
void* operator new(std::size_t n) {
    if (countAllocations) ++allocations;
    if (void* p = std::malloc(n ? n : 1)) return p;
    throw std::bad_alloc();
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }
void* operator new[](std::size_t n) { return ::operator new(n); }
void operator delete[](void* p) noexcept { ::operator delete(p); }
void operator delete[](void* p, std::size_t) noexcept { ::operator delete(p); }

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)
#define CHECK_NEAR(a, b, eps) do { const double va = (a), vb = (b); if (std::fabs(va - vb) > (eps)) { std::fprintf(stderr, "FAIL %s:%d: %s=%g vs %s=%g\n", __FILE__, __LINE__, #a, va, #b, vb); ++failures; } } while (0)

constexpr int kRate = 48000;
constexpr double kPi = 3.14159265358979323846;
constexpr float kMinHz = 10.f;
constexpr float kMaxHz = 24000.f;
constexpr int kBands = 96;

std::vector<float> StereoSine(int frames, float amp, double hz, int rate = kRate) {
    std::vector<float> v(static_cast<size_t>(frames) * 2);
    for (int i = 0; i < frames; ++i) {
        const float s = amp * static_cast<float>(std::sin(2.0 * kPi * hz * i / rate));
        v[static_cast<size_t>(i) * 2] = s;
        v[static_cast<size_t>(i) * 2 + 1] = s;
    }
    return v;
}

int BandOf(double hz) {
    const double ratio = std::log(static_cast<double>(kMaxHz) / kMinHz);
    return static_cast<int>(std::floor(std::log(hz / kMinHz) / ratio * kBands));
}

void TestDisabledTapWritesNothing() {
    auto* tap = new SpectrumTap();
    const auto in = StereoSine(4096, 0.5f, 1000.0);
    tap->Write(in.data(), 4096, 2, kRate);
    CHECK(tap->Written() == 0u);
    std::vector<float> dst(2048);
    CHECK(!tap->Snapshot(dst.data(), 2048));
    delete tap;
}

void TestWriteIsAllocationFreeAndDownmixes() {
    auto* tap = new SpectrumTap();
    tap->SetEnabled(true);
    std::vector<float> in(256 * 2);
    for (int i = 0; i < 256; ++i) { in[i * 2] = 1.f; in[i * 2 + 1] = 0.f; }
    allocations = 0;
    countAllocations = true;
    for (int i = 0; i < 40; ++i) tap->Write(in.data(), 256, 2, kRate);  // > capacity: wraps
    countAllocations = false;
    CHECK(allocations.load() == 0);
    CHECK(tap->Written() == 40u * 256u);
    CHECK(tap->SampleRate() == kRate);
    std::vector<float> dst(2048);
    CHECK(tap->Snapshot(dst.data(), 2048));
    for (float v : dst) CHECK_NEAR(v, 0.5, 1e-7);  // (L + R) / 2
    // Too large a window, or more than written, is refused.
    CHECK(!tap->Snapshot(dst.data(), SpectrumTap::kCapacity + 1));
    delete tap;
}

void TestSnapshotIsTheNewestWindowInOrder() {
    auto* tap = new SpectrumTap();
    tap->SetEnabled(true);
    std::vector<float> ramp(3000);
    for (int i = 0; i < 3000; ++i) ramp[i] = static_cast<float>(i);
    for (int k = 0; k < 4; ++k) tap->Write(ramp.data(), 3000, 1, kRate);  // 12000 written, wrapped
    std::vector<float> dst(2048);
    CHECK(tap->Snapshot(dst.data(), 2048));
    // Newest 2048 samples: the last 2048 of the final ramp (952..2999), oldest first.
    for (int i = 0; i < 2048; ++i) CHECK_NEAR(dst[i], 952 + i, 0.0);
    delete tap;
}

void TestSineReadsAtItsLevelInItsBand() {
    SpectrumAnalyzer analyzer;
    auto* tap = new SpectrumTap();
    tap->SetEnabled(true);
    // 1 kHz is not bin-centred at 48 kHz / 2048: the Hann scalloping loss is ≤ 1.42 dB.
    const auto in = StereoSine(4096, 0.5f, 1000.0);
    tap->Write(in.data(), 4096, 2, kRate);
    std::vector<float> bands(kBands);
    CHECK(analyzer.Analyze(*tap, bands.data(), kBands, kMinHz, kMaxHz));
    const int b = BandOf(1000.0);
    const float peak = *std::max_element(bands.begin(), bands.end());
    CHECK(bands[b] >= peak - 0.01f || bands[b + 1] >= peak - 0.01f || bands[b - 1] >= peak - 0.01f);
    CHECK_NEAR(peak, 20.0 * std::log10(0.5), 1.6);  // −6.02 dBFS
    // Far from the tone the Hann leakage is well below it.
    CHECK(bands[BandOf(100.0)] < peak - 60.f);
    CHECK(bands[BandOf(10000.0)] < peak - 60.f);
    delete tap;
}

void TestBinCentredFullScaleSineReadsZeroDbfs() {
    SpectrumAnalyzer analyzer;
    std::vector<float> mono(SpectrumAnalyzer::kFftSize);
    const double hz = 64.0 * kRate / SpectrumAnalyzer::kFftSize;  // bin 64 = 1500 Hz
    for (int i = 0; i < SpectrumAnalyzer::kFftSize; ++i) mono[i] = static_cast<float>(std::sin(2.0 * kPi * hz * i / kRate));
    std::vector<float> bands(kBands);
    analyzer.AnalyzeSamples(mono.data(), kRate, bands.data(), kBands, kMinHz, kMaxHz);
    CHECK_NEAR(*std::max_element(bands.begin(), bands.end()), 0.0, 0.05);
}

void TestSilenceAndNoWindowAndAboveNyquist() {
    SpectrumAnalyzer analyzer;
    auto* tap = new SpectrumTap();
    std::vector<float> bands(kBands, 7.f);
    CHECK(!analyzer.Analyze(*tap, bands.data(), kBands, kMinHz, kMaxHz));  // nothing tapped yet
    CHECK(bands[0] == 7.f);
    tap->SetEnabled(true);
    std::vector<float> zeros(4096 * 2, 0.f);
    tap->Write(zeros.data(), 4096, 2, 22050);
    CHECK(analyzer.Analyze(*tap, bands.data(), kBands, kMinHz, kMaxHz));
    for (float v : bands) CHECK(v == SpectrumAnalyzer::kFloorDb);
    // At 22.05 kHz the bands above 11.025 kHz are past Nyquist: floor, never garbage.
    const auto in = StereoSine(4096, 0.5f, 1000.0, 22050);
    tap->Write(in.data(), 4096, 2, 22050);
    CHECK(analyzer.Analyze(*tap, bands.data(), kBands, kMinHz, kMaxHz));
    CHECK(bands[kBands - 1] == SpectrumAnalyzer::kFloorDb);
    delete tap;
}

void TestBusTapsBeforeTheLimiterAndOnlyWhenEnabled() {
    DspParams p;
    p.ditherOn = false;
    p.sampleRate = kRate;
    p.limiterOn = true;
    p.limiterCeilingDb = -6.f;
    p.trimDb = 6.f;  // 0.5 → 1.0 into the limiter
    auto* bus = new DspBus();
    bus->Configure(p);
    bus->SourceFramesFor(0);
    const auto in = StereoSine(8192, 0.5f, 1000.0);
    std::vector<float> out(in.size());

    // Off: the callback path leaves the tap empty.
    for (int off = 0; off < 2048; off += 256) bus->Process(in.data() + off * 2, 256, out.data() + off * 2, 256, 2);
    CHECK(bus->Spectrum().Written() == 0u);

    bus->Spectrum().SetEnabled(true);
    allocations = 0;
    countAllocations = true;
    for (int off = 2048; off < 8192; off += 256) bus->Process(in.data() + off * 2, 256, out.data() + off * 2, 256, 2);
    countAllocations = false;
    CHECK(allocations.load() == 0);
    CHECK(bus->Spectrum().Written() == 6144u);

    // The tap saw the +6 dB trimmed signal (~0 dBFS), the output stays under the −6 dB ceiling.
    SpectrumAnalyzer analyzer;
    std::vector<float> bands(kBands);
    CHECK(analyzer.Analyze(bus->Spectrum(), bands.data(), kBands, kMinHz, kMaxHz));
    CHECK_NEAR(*std::max_element(bands.begin(), bands.end()), 0.0, 1.6);
    float outPeak = 0.f;
    for (size_t i = out.size() / 2; i < out.size(); ++i) outPeak = std::max(outPeak, std::fabs(out[i]));
    CHECK(outPeak <= std::pow(10.f, -6.f / 20.f) + 1e-6f);
    bus->Spectrum().SetEnabled(false);
    delete bus;
}

void TestUnityBusIsStillTappedAndBitExact() {
    DspParams p;
    p.ditherOn = false;
    p.limiterOn = false;
    p.sampleRate = kRate;
    auto* bus = new DspBus();
    bus->Configure(p);
    bus->SourceFramesFor(0);
    bus->Spectrum().SetEnabled(true);
    const auto in = StereoSine(4096, 0.25f, 440.0);
    std::vector<float> out(in.size());
    for (int off = 0; off < 4096; off += 256) bus->Process(in.data() + off * 2, 256, out.data() + off * 2, 256, 2);
    CHECK(bus->IsUnity());
    CHECK(out == in);
    CHECK(bus->Spectrum().Written() == 4096u);
    delete bus;
}

// Reviewer (BN-213): a snapshot the writer overwrote while it was being copied is rejected. The
// writer stores samples before it publishes the new write index, so the lap check must also
// cover the block in flight (seqlock reservation), not only the published index. Writer and
// reader run flat out on two threads; every accepted window must be one contiguous ramp.
void TestConcurrentSnapshotsAreNeverTorn() {
    auto* tap = new SpectrumTap();
    tap->SetEnabled(true);
    std::atomic<bool> stop{false};
    std::thread writer([&] {
        // Large blocks widen the window in which a block is stored but not yet published.
        std::vector<float> block(7000);
        uint32_t next = 0;
        while (!stop.load(std::memory_order_relaxed)) {
            for (float& v : block) { v = static_cast<float>(next); next = (next + 1) & 0xFFFFFu; }
            tap->Write(block.data(), static_cast<int>(block.size()), 1, kRate);
        }
    });
    std::vector<float> dst(2048);
    int accepted = 0, torn = 0;
    const auto until = std::chrono::steady_clock::now() + std::chrono::milliseconds(400);
    while (std::chrono::steady_clock::now() < until) {
        if (!tap->Snapshot(dst.data(), 2048)) continue;
        ++accepted;
        for (int i = 1; i < 2048; ++i) {
            const uint32_t a = static_cast<uint32_t>(dst[i - 1]), b = static_cast<uint32_t>(dst[i]);
            if (((a + 1) & 0xFFFFFu) != b) { ++torn; break; }
        }
    }
    stop.store(true);
    writer.join();
    if (torn) std::fprintf(stderr, "torn windows: %d of %d accepted\n", torn, accepted);
    CHECK(accepted > 0);
    CHECK(torn == 0);
    delete tap;
}

}  // namespace

int main() {
    TestDisabledTapWritesNothing();
    TestWriteIsAllocationFreeAndDownmixes();
    TestSnapshotIsTheNewestWindowInOrder();
    TestSineReadsAtItsLevelInItsBand();
    TestBinCentredFullScaleSineReadsZeroDbfs();
    TestSilenceAndNoWindowAndAboveNyquist();
    TestBusTapsBeforeTheLimiterAndOnlyWhenEnabled();
    TestUnityBusIsStillTappedAndBitExact();
    TestConcurrentSnapshotsAreNeverTorn();
    if (failures) {
        std::fprintf(stderr, "spectrum_tests: %d failure(s)\n", failures);
        return 1;
    }
    std::printf("spectrum_tests: OK\n");
    return 0;
}
