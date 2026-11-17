// Host tests for §8.6 output policy helpers: rate selection, retry rate, buffer
// rounding, bit-depth mapping and float → integer conversion.
#include "output_policy.h"

#include <cstdio>
#include <initializer_list>

using namespace trackforge;

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)

OutputConfig WithRates(std::initializer_list<int> rates, int forced = 0) {
    OutputConfig c;
    c.forcedRateHz = forced;
    for (int r : rates) c.supportedRates[c.supportedRateCount++] = r;
    return c;
}

void TestMatchSourceWithAnySink() {
    const OutputConfig any;
    CHECK(ChooseOutputRate(44100, any) == 44100);
    CHECK(ChooseOutputRate(96000, any) == 96000);
    CHECK(ChooseOutputRate(352800, any) == kEngineRateCap);  // R8.6-04 cap
    CHECK(ChooseOutputRate(0, any) == 48000);                 // unknown source
}

void TestForcedRateWins() {
    // R8.6-05: the resolved forced rate (profile override > global) beats match-source.
    CHECK(ChooseOutputRate(44100, WithRates({}, 96000)) == 96000);
    CHECK(ChooseOutputRate(44100, WithRates({44100, 48000}, 96000)) == 48000);  // not listed → nearest
}

void TestNearestSupportedRate() {
    const OutputConfig phone = WithRates({48000});
    CHECK(ChooseOutputRate(44100, phone) == 48000);
    CHECK(ChooseOutputRate(96000, phone) == 48000);

    const OutputConfig dac = WithRates({44100, 48000, 88200, 96000, 176400, 192000});
    CHECK(ChooseOutputRate(88200, dac) == 88200);
    // Same family first: 22.05 kHz → 44.1 kHz, 32 kHz → 48 kHz.
    CHECK(ChooseOutputRate(22050, dac) == 44100);
    CHECK(ChooseOutputRate(32000, dac) == 48000);
    // DXD above the cap → the highest listed rate ≤ the cap.
    CHECK(ChooseOutputRate(352800, dac) == 192000);

    // No same-family rate above: take the next higher rate.
    const OutputConfig odd = WithRates({48000, 96000});
    CHECK(ChooseOutputRate(88200, odd) == 96000);
    // Unlisted rates above the cap are ignored.
    CHECK(ChooseOutputRate(44100, WithRates({384000, 48000})) == 48000);
}

void TestAlternateRateForRetry() {
    const OutputConfig dac = WithRates({44100, 48000, 96000});
    CHECK(AlternateRate(96000, dac) == 48000);
    CHECK(AlternateRate(44100, dac) == 48000);
    CHECK(AlternateRate(48000, WithRates({48000})) == 0);
    CHECK(AlternateRate(48000, OutputConfig{}) == 0);
}

void TestBufferRounding() {
    CHECK(RoundBufferFrames(0, 192, 4096) == 0);       // auto
    CHECK(RoundBufferFrames(256, 192, 4096) == 384);    // up to a burst multiple
    CHECK(RoundBufferFrames(384, 192, 4096) == 384);
    CHECK(RoundBufferFrames(8192, 192, 4096) == 4032);  // clamped to the last burst multiple ≤ capacity
    CHECK(RoundBufferFrames(10, 192, 4096) == 192);
    // §19.4 "1 / 2 / 4 / 8 bursts" (BN-263): a negative request counts bursts.
    CHECK(RoundBufferFrames(-1, 192, 4096) == 192);
    CHECK(RoundBufferFrames(-2, 192, 4096) == 384);
    CHECK(RoundBufferFrames(-8, 192, 4096) == 1536);
    CHECK(RoundBufferFrames(-8, 960, 4096) == 3840);   // clamped to capacity, still a burst multiple
    CHECK(RoundBufferFrames(-4, 0, 4096) == 4);        // unknown burst: one frame per burst
}

void TestBitDepthMapping() {
    CHECK(RequestedIntegerBits(0, 34) == 0);   // auto = float
    CHECK(RequestedIntegerBits(32, 34) == 0);  // 32 = 32-bit float (BN-032)
    CHECK(RequestedIntegerBits(16, 26) == 16);
    CHECK(RequestedIntegerBits(24, 31) == 24);
    CHECK(RequestedIntegerBits(24, 30) == 0);  // integer 24 only on API 31+
}

void TestConversions() {
    const float in[] = {0.f, 0.5f, -0.5f, 1.f, -1.f, 2.f, 4000.f / 32768.f};
    int16_t i16[7];
    ConvertFloatToI16(in, i16, 7);
    CHECK(i16[0] == 0 && i16[1] == 16384 && i16[2] == -16384);
    CHECK(i16[3] == 32767 && i16[4] == -32768 && i16[5] == 32767);
    CHECK(i16[6] == 4000);  // dithered/quantized bus levels convert exactly

    uint8_t i24[7 * 3];
    ConvertFloatToI24Packed(in, i24, 7);
    auto at24 = [&](int i) {
        int32_t v = i24[i * 3] | (i24[i * 3 + 1] << 8) | (i24[i * 3 + 2] << 16);
        if (v & 0x800000) v |= static_cast<int32_t>(0xFF000000);
        return v;
    };
    CHECK(at24(1) == 4194304 && at24(2) == -4194304);
    CHECK(at24(3) == 8388607 && at24(4) == -8388608);

    int32_t i32[7];
    ConvertFloatToI32(in, i32, 7);
    CHECK(i32[1] == 1073741824 && i32[3] == 2147483647 && i32[4] == -2147483647 - 1);
}

}  // namespace

int main() {
    TestMatchSourceWithAnySink();
    TestForcedRateWins();
    TestNearestSupportedRate();
    TestAlternateRateForRetry();
    TestBufferRounding();
    TestBitDepthMapping();
    TestConversions();
    std::printf("output policy checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
