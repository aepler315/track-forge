#pragma once

#include <cstdint>
#include <cstring>

// Output policy helpers (§8.6): stream-rate selection, buffer sizing and the
// float → integer conversion for delivered integer formats. Pure functions so
// the host tests can pin them down without a device.

namespace trackforge {

/** Engine-rate cap (R8.6-04). */
inline constexpr int kEngineRateCap = 192000;

/** Host-supplied output configuration (§19.4 audio settings, §8.6 policy). */
struct OutputConfig {
    enum PerfMode : int { kPerfAuto = 0, kPerfLowLatency = 1, kPerfPowerSaving = 2 };
    /** R8.6-02. Auto = PowerSaving, LowLatency while the metronome/count-in is active. */
    int perfMode = kPerfAuto;
    /** R8.6-07 / BN-032: 0 auto (= float32), 16, 24 (integer), 32 (= float32). */
    int bitDepth = 0;
    /**
     * 0 = auto (2× burst in low-latency mode, framework default otherwise); > 0 frames;
     * < 0 = that many bursts (BN-263, resolved at stream open by RoundBufferFrames).
     */
    int bufferFrames = 0;
    /** R8.6-08: 0 fast, 1 balanced, 2 audiophile. */
    int resamplerQuality = 1;
    /**
     * Resolved forced stream rate: output-profile override > global forced rate
     * (R8.6-05, resolved by the host). 0 = match source.
     */
    int forcedRateHz = 0;
    /** Rates the routed sink lists (AudioDeviceInfo.getSampleRates); empty = any. */
    static constexpr int kMaxRates = 16;
    int supportedRates[kMaxRates]{};
    int supportedRateCount = 0;

    bool SameStreamShape(const OutputConfig& o) const {
        if (perfMode != o.perfMode || bitDepth != o.bitDepth || bufferFrames != o.bufferFrames ||
            forcedRateHz != o.forcedRateHz || supportedRateCount != o.supportedRateCount) {
            return false;
        }
        for (int i = 0; i < supportedRateCount; ++i) {
            if (supportedRates[i] != o.supportedRates[i]) return false;
        }
        return true;
    }
};

namespace output_policy_detail {
inline bool SameFamily(int a, int b) {
    if (a <= 0 || b <= 0) return false;
    const bool a44 = a % 11025 == 0;
    const bool b44 = b % 11025 == 0;
    const bool a48 = a % 8000 == 0;
    const bool b48 = b % 8000 == 0;
    return (a44 && b44) || (a48 && b48 && !a44 && !b44);
}
}  // namespace output_policy_detail

/**
 * Nearest usable rate for [target] among [supported] (R8.6-04): the rate itself
 * when listed; else the lowest same-family (44.1 k / 48 k) rate ≥ target; else the
 * next higher rate; a target above every listed rate takes the highest listed
 * rate ≤ the cap. An empty list means any rate (target capped).
 */
inline int NearestSupportedRate(int target, const int* supported, int count) {
    if (target <= 0) target = 48000;
    if (target > kEngineRateCap) target = kEngineRateCap + 1;  // forces the "above all" branch
    int best_family = 0, best_higher = 0, highest = 0;
    bool any = false;
    for (int i = 0; i < count; ++i) {
        const int r = supported ? supported[i] : 0;
        if (r <= 0 || r > kEngineRateCap) continue;
        any = true;
        if (r == target) return r;
        if (r > highest) highest = r;
        if (r > target) {
            if (output_policy_detail::SameFamily(r, target) && (best_family == 0 || r < best_family)) best_family = r;
            if (best_higher == 0 || r < best_higher) best_higher = r;
        }
    }
    if (!any) return target > kEngineRateCap ? kEngineRateCap : target;
    if (best_family) return best_family;
    if (best_higher) return best_higher;
    return highest;
}

/**
 * Stream rate to request (R8.6-03..05): the resolved forced rate when set, else
 * the source rate, each mapped onto the sink's supported rates and the cap.
 */
inline int ChooseOutputRate(int source_rate, const OutputConfig& cfg) {
    const int target = cfg.forcedRateHz > 0 ? cfg.forcedRateHz : source_rate;
    return NearestSupportedRate(target, cfg.supportedRates, cfg.supportedRateCount);
}

/** Retry rate after an open failure at [failed]: the closest other listed rate, or 0. */
inline int AlternateRate(int failed, const OutputConfig& cfg) {
    int best = 0;
    long best_diff = 0;
    for (int i = 0; i < cfg.supportedRateCount; ++i) {
        const int r = cfg.supportedRates[i];
        if (r <= 0 || r == failed || r > kEngineRateCap) continue;
        const long diff = r > failed ? static_cast<long>(r - failed) : static_cast<long>(failed - r);
        if (best == 0 || diff < best_diff) {
            best = r;
            best_diff = diff;
        }
    }
    return best;
}

/**
 * Manual buffer size rounded up to a burst multiple and clamped to capacity (R8.6-02). 0 = auto;
 * a negative request is that many bursts (§19.4 "1 / 2 / 4 / 8 bursts", BN-263) — the burst is
 * only known once the stream is open, so the host cannot convert it to frames itself.
 */
inline int RoundBufferFrames(int requested, int burst, int capacity) {
    if (requested == 0) return 0;
    if (burst <= 0) burst = 1;
    if (requested < 0) requested = (requested < -64 ? 64 : -requested) * burst;
    int frames = ((requested + burst - 1) / burst) * burst;
    if (capacity > 0 && frames > capacity) frames = (capacity / burst) * burst;
    if (frames < burst) frames = burst;
    return frames;
}

/** Integer bits a requested bit depth maps to on this API level (R8.6-07); 0 = float. */
inline int RequestedIntegerBits(int bit_depth, int api_level) {
    if (bit_depth == 16) return 16;
    if (bit_depth == 24) return api_level >= 31 ? 24 : 0;
    return 0;  // auto and 32 (= 32-bit float, BN-032)
}

inline int32_t ClampToInt(double v, double lo, double hi) {
    if (v < lo) v = lo;
    if (v > hi) v = hi;
    return static_cast<int32_t>(v);
}

/** Float bus → delivered integer PCM. Allocation-free; [samples] interleaved values. */
inline void ConvertFloatToI16(const float* in, int16_t* out, size_t samples) {
    for (size_t i = 0; i < samples; ++i) {
        const double v = static_cast<double>(in[i]) * 32768.0;
        out[i] = static_cast<int16_t>(ClampToInt(v < 0 ? v - 0.5 : v + 0.5, -32768.0, 32767.0));
    }
}

inline void ConvertFloatToI24Packed(const float* in, uint8_t* out, size_t samples) {
    for (size_t i = 0; i < samples; ++i) {
        const double v = static_cast<double>(in[i]) * 8388608.0;
        const int32_t s = ClampToInt(v < 0 ? v - 0.5 : v + 0.5, -8388608.0, 8388607.0);
        out[i * 3 + 0] = static_cast<uint8_t>(s & 0xFF);
        out[i * 3 + 1] = static_cast<uint8_t>((s >> 8) & 0xFF);
        out[i * 3 + 2] = static_cast<uint8_t>((s >> 16) & 0xFF);
    }
}

inline void ConvertFloatToI32(const float* in, int32_t* out, size_t samples) {
    for (size_t i = 0; i < samples; ++i) {
        const double v = static_cast<double>(in[i]) * 2147483648.0;
        out[i] = ClampToInt(v < 0 ? v - 0.5 : v + 0.5, -2147483648.0, 2147483647.0);
    }
}

}  // namespace trackforge
