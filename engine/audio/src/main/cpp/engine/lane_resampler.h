#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace trackforge {

/**
 * Per-lane sample-rate converter (§8.1 / §8.6): source rate → engine/stream rate.
 *
 * Quality maps to soxr recipes when TF_HAVE_SOXR (§8.6 [R8.6-08], BN-267):
 *   Fast → SOXR_LQ, Balanced → SOXR_HQ (20-bit), Audiophile → SOXR_VHQ.
 * Without soxr, rates must match (passthrough) or a simple linear interpolator
 * keeps the pipeline audible until prebuilts land.
 *
 * Process is called only from the decode worker (not the Oboe callback).
 */
class LaneResampler {
public:
    enum class Quality : int {
        Fast = 0,
        Balanced = 1,
        Audiophile = 2,
    };

    LaneResampler();
    ~LaneResampler();

    LaneResampler(const LaneResampler&) = delete;
    LaneResampler& operator=(const LaneResampler&) = delete;

    /**
     * Configure rates and quality. channels is always engine layout (stereo).
     * Safe to call when the worker is stopped (Open/Seek path).
     */
    bool Configure(int source_rate, int engine_rate, int channels, Quality quality);

    /** Drop internal delay line (seek / reconfigure). */
    void Reset();

    /**
     * Resample up to [in_frames] of interleaved float [in] into [out]
     * (capacity out_cap samples). Writes how many *source frames* were consumed
     * into [in_frames_consumed] when non-null. Returns engine-rate samples written.
     * When flushing at EOS, pass in=nullptr and in_frames=0 until 0 is returned.
     */
    size_t Process(const float* in,
                   size_t in_frames,
                   float* out,
                   size_t out_cap_samples,
                   size_t* in_frames_consumed = nullptr);

    /** True when source_rate == engine_rate (or either side unset). */
    bool IsPassthrough() const { return passthrough_; }

    int SourceRate() const { return source_rate_; }
    int EngineRate() const { return engine_rate_; }
    Quality GetQuality() const { return quality_; }

    static const char* QualityName(Quality q);

    /**
     * soxr recipe for [q] (R8.6-08: fast/balanced/audiophile = LQ/HQ/VHQ). The values are soxr.h's
     * SOXR_LQ (1), SOXR_HQ (= SOXR_20_BITQ, 4) and SOXR_VHQ (= SOXR_28_BITQ, 6); lane_resampler.cpp
     * static_asserts them when soxr is built in. Header-only so host tests check it without soxr.
     */
    static constexpr unsigned long SoxrRecipe(Quality q) {
        return q == Quality::Fast ? 1ul : (q == Quality::Audiophile ? 6ul : 4ul);
    }

private:
    void DestroyBackend();
    bool CreateSoxr();
    size_t ProcessLinear(const float* in, size_t in_frames, float* out, size_t out_cap_samples,
                         size_t* in_frames_consumed);
    size_t ProcessSoxr(const float* in, size_t in_frames, float* out, size_t out_cap_samples,
                       size_t* in_frames_consumed);

    int source_rate_ = 0;
    int engine_rate_ = 0;
    int channels_ = 2;
    Quality quality_ = Quality::Balanced;
    bool passthrough_ = true;

#if defined(TF_HAVE_SOXR)
    void* soxr_ = nullptr;  // soxr_t
#endif

    // Linear fallback state (phase in source-frame units).
    double phase_ = 0.0;
    std::vector<float> hold_;  // last source frame (channels floats)
    bool hold_valid_ = false;
};

}  // namespace trackforge
