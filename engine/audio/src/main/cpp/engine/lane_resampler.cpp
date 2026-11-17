#include "lane_resampler.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstring>

#if defined(TF_HAVE_SOXR)
#include <soxr.h>
#endif

#define TF_LOG_TAG "TrackForgeSoxr"
#define TF_LOGI(...) __android_log_print(ANDROID_LOG_INFO, TF_LOG_TAG, __VA_ARGS__)
#define TF_LOGW(...) __android_log_print(ANDROID_LOG_WARN, TF_LOG_TAG, __VA_ARGS__)

namespace trackforge {

const char* LaneResampler::QualityName(Quality q) {
    switch (q) {
        case Quality::Fast: return "fast/QQ";
        case Quality::Audiophile: return "audiophile/VHQ";
        case Quality::Balanced:
        default: return "balanced/MQ";
    }
}

LaneResampler::LaneResampler() = default;

LaneResampler::~LaneResampler() {
    DestroyBackend();
}

void LaneResampler::DestroyBackend() {
#if defined(TF_HAVE_SOXR)
    if (soxr_) {
        soxr_delete(static_cast<soxr_t>(soxr_));
        soxr_ = nullptr;
    }
#endif
    phase_ = 0.0;
    hold_valid_ = false;
    hold_.clear();
}

bool LaneResampler::Configure(int source_rate, int engine_rate, int channels, Quality quality) {
    if (source_rate <= 0 || engine_rate <= 0 || channels <= 0) {
        return false;
    }
    DestroyBackend();
    source_rate_ = source_rate;
    engine_rate_ = engine_rate;
    channels_ = channels;
    quality_ = quality;
    passthrough_ = (source_rate_ == engine_rate_);
    hold_.assign(static_cast<size_t>(channels_), 0.f);

    if (passthrough_) {
        TF_LOGI("resampler passthrough %d Hz ch=%d", source_rate_, channels_);
        return true;
    }

#if defined(TF_HAVE_SOXR)
    if (CreateSoxr()) {
        TF_LOGI("soxr %s: %d → %d Hz ch=%d", QualityName(quality_), source_rate_, engine_rate_,
                channels_);
        return true;
    }
    TF_LOGW("soxr_create failed — falling back to linear interpolator");
#endif
    TF_LOGI("linear resampler: %d → %d Hz ch=%d", source_rate_, engine_rate_, channels_);
    return true;
}

void LaneResampler::Reset() {
    phase_ = 0.0;
    hold_valid_ = false;
#if defined(TF_HAVE_SOXR)
    if (soxr_) {
        soxr_clear(static_cast<soxr_t>(soxr_));
    }
#endif
}

#if defined(TF_HAVE_SOXR)
bool LaneResampler::CreateSoxr() {
    soxr_error_t err = nullptr;
    // R8.6-08 (BN-267): fast/balanced/audiophile = LQ/HQ/VHQ (was QQ/MQ/VHQ).
    static_assert(SoxrRecipe(Quality::Fast) == SOXR_LQ, "Fast = soxr LQ");
    static_assert(SoxrRecipe(Quality::Balanced) == SOXR_HQ, "Balanced = soxr HQ");
    static_assert(SoxrRecipe(Quality::Audiophile) == SOXR_VHQ, "Audiophile = soxr VHQ");
    const unsigned long recipe = SoxrRecipe(quality_);
    const soxr_io_spec_t io = soxr_io_spec(SOXR_FLOAT32_I, SOXR_FLOAT32_I);
    const soxr_quality_spec_t q = soxr_quality_spec(recipe, 0);
    // Single-threaded: decode worker owns the instance.
    const soxr_runtime_spec_t runtime = soxr_runtime_spec(1);

    soxr_t h = soxr_create(
        static_cast<double>(source_rate_),
        static_cast<double>(engine_rate_),
        static_cast<unsigned>(channels_),
        &err,
        &io,
        &q,
        &runtime);
    if (!h || err) {
        if (h) soxr_delete(h);
        TF_LOGW("soxr_create: %s", err ? err : "null handle");
        return false;
    }
    soxr_ = h;
    return true;
}
#endif

size_t LaneResampler::Process(const float* in,
                              size_t in_frames,
                              float* out,
                              size_t out_cap_samples,
                              size_t* in_frames_consumed) {
    if (in_frames_consumed) *in_frames_consumed = 0;
    if (!out || out_cap_samples == 0) return 0;
    const size_t ch = static_cast<size_t>(channels_ > 0 ? channels_ : 1);

    if (passthrough_) {
        if (!in || in_frames == 0) return 0;
        const size_t want = in_frames * ch;
        const size_t n = want < out_cap_samples ? want : out_cap_samples;
        const size_t frames = n / ch;
        const size_t samples = frames * ch;
        std::memcpy(out, in, samples * sizeof(float));
        if (in_frames_consumed) *in_frames_consumed = frames;
        return samples;
    }

#if defined(TF_HAVE_SOXR)
    if (soxr_) {
        return ProcessSoxr(in, in_frames, out, out_cap_samples, in_frames_consumed);
    }
#endif
    return ProcessLinear(in, in_frames, out, out_cap_samples, in_frames_consumed);
}

#if defined(TF_HAVE_SOXR)
size_t LaneResampler::ProcessSoxr(const float* in,
                                  size_t in_frames,
                                  float* out,
                                  size_t out_cap_samples,
                                  size_t* in_frames_consumed) {
    const size_t ch = static_cast<size_t>(channels_);
    const size_t out_frames_cap = out_cap_samples / ch;
    if (out_frames_cap == 0) return 0;

    size_t idone = 0;
    size_t odone = 0;
    const soxr_error_t err = soxr_process(
        static_cast<soxr_t>(soxr_),
        in,
        in ? in_frames : 0,
        &idone,
        out,
        out_frames_cap,
        &odone);
    if (err) {
        TF_LOGW("soxr_process: %s", err);
        return 0;
    }
    if (in_frames_consumed) *in_frames_consumed = idone;
    return odone * ch;
}
#endif

size_t LaneResampler::ProcessLinear(const float* in,
                                    size_t in_frames,
                                    float* out,
                                    size_t out_cap_samples,
                                    size_t* in_frames_consumed) {
    if (source_rate_ <= 0 || engine_rate_ <= 0) return 0;
    const int ch = channels_;
    const size_t out_frames_cap = out_cap_samples / static_cast<size_t>(ch);
    if (out_frames_cap == 0) return 0;
    if (!in || in_frames == 0) {
        if (in_frames_consumed) *in_frames_consumed = 0;
        return 0;
    }

    const double step = static_cast<double>(source_rate_) / static_cast<double>(engine_rate_);
    size_t out_frames = 0;

    auto sample_at = [&](double pos, int c) -> float {
        if (pos < 0.0) pos = 0.0;
        const size_t i0 = static_cast<size_t>(pos);
        const size_t i1 = i0 + 1;
        const float frac = static_cast<float>(pos - static_cast<double>(i0));
        float s0 = 0.f;
        float s1 = 0.f;
        if (i0 < in_frames) {
            s0 = in[i0 * static_cast<size_t>(ch) + static_cast<size_t>(c)];
        } else if (hold_valid_) {
            s0 = hold_[static_cast<size_t>(c)];
        }
        if (i1 < in_frames) {
            s1 = in[i1 * static_cast<size_t>(ch) + static_cast<size_t>(c)];
        } else {
            s1 = s0;
        }
        return s0 + (s1 - s0) * frac;
    };

    while (out_frames < out_frames_cap) {
        if (phase_ >= static_cast<double>(in_frames) - 1e-9) break;
        for (int c = 0; c < ch; ++c) {
            out[out_frames * static_cast<size_t>(ch) + static_cast<size_t>(c)] =
                sample_at(phase_, c);
        }
        phase_ += step;
        ++out_frames;
    }

    // Consume whole input block; residual phase carries to next call.
    if (in_frames_consumed) *in_frames_consumed = in_frames;
    if (in_frames > 0) {
        for (int c = 0; c < ch; ++c) {
            hold_[static_cast<size_t>(c)] =
                in[(in_frames - 1) * static_cast<size_t>(ch) + static_cast<size_t>(c)];
        }
        hold_valid_ = true;
        phase_ -= static_cast<double>(in_frames);
        if (phase_ < 0.0) phase_ = 0.0;
    }
    return out_frames * static_cast<size_t>(ch);
}

}  // namespace trackforge
