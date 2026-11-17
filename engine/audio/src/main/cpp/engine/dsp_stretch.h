#pragma once

#include <algorithm>
#include <cmath>
#include <cstring>
#include <vector>

#if defined(TF_HAVE_STRETCH)
#include "signalsmith-stretch.h"
#endif

namespace trackforge {

/**
 * Pitch-locked time-stretch / pitch-shift (§8.5) using signalsmith-stretch when available.
 *
 * Tempo ratio: source frames per output frame (0.25…2.0). Pitch in semitones + cents.
 * At unity (ratio≈1, pitch≈0) Process is a passthrough.
 *
 * Position honesty: the engine pulls SourceFramesFor(outFrames) from the decode lane,
 * so DecodeLane::PositionMs remains source-time.
 */
struct StretchParams {
    float tempoRatio = 1.f;      // 0.25 … 2.0  (playback speed)
    float pitchSemitones = 0.f;  // -12 … +12
    float pitchCents = 0.f;      // -100 … +100 (fine)
    bool formantPreserve = true;
};

class TimeStretchStage {
public:
    void Configure(const StretchParams& p, int sampleRate, int channels) {
        params_ = p;
        params_.tempoRatio = Clamp(params_.tempoRatio, 0.25f, 2.f);
        params_.pitchSemitones = Clamp(params_.pitchSemitones, -12.f, 12.f);
        params_.pitchCents = Clamp(params_.pitchCents, -100.f, 100.f);
        if (sampleRate <= 0) sampleRate = 48000;
        if (channels < 1) channels = 2;
        const bool needCfg = sampleRate != sampleRate_ || channels != channels_ || !configured_;
        sampleRate_ = sampleRate;
        channels_ = channels > 2 ? 2 : channels;  // stretch stereo max for M1
        active_ = NeedsStretch(params_);
#if defined(TF_HAVE_STRETCH)
        if (needCfg) {
            EnsurePlanar(2048);
            stretch_.presetCheaper(channels_, static_cast<float>(sampleRate_), true);
            stretch_.reset();
            configured_ = true;
        }
        if (active_) {
            const float semis = params_.pitchSemitones + params_.pitchCents * 0.01f;
            // Tonality limit ~8 kHz preserves some timbre under large shifts.
            const float tonality = 8000.f / static_cast<float>(sampleRate_);
            stretch_.setTransposeSemitones(semis, tonality);
            if (params_.formantPreserve) {
                stretch_.setFormantFactor(1.f, true);
                stretch_.setFormantBase(200.f / static_cast<float>(sampleRate_));
            } else {
                stretch_.setFormantFactor(1.f, false);
            }
        } else {
            stretch_.setTransposeSemitones(0.f);
            stretch_.setFormantFactor(1.f, false);
        }
#else
        (void)needCfg;
        configured_ = true;
#endif
        fracAcc_ = 0.0;
    }

    void SetSampleRate(int sampleRate) {
        if (sampleRate <= 0 || sampleRate == sampleRate_) return;
        Configure(params_, sampleRate, channels_);
    }

    void Reset() {
#if defined(TF_HAVE_STRETCH)
        if (configured_) stretch_.reset();
#endif
        fracAcc_ = 0.0;
    }

    bool IsActive() const { return active_; }

    StretchParams Params() const { return params_; }

    /** Source (input) frames required to produce [outFrames] of output. */
    int SourceFramesFor(int outFrames) {
        if (outFrames <= 0) return 0;
        if (!active_) return outFrames;
        // tempoRatio = playback speed: 0.5× consumes half as much source per wall-clock output.
        fracAcc_ += static_cast<double>(outFrames) * static_cast<double>(params_.tempoRatio);
        int n = static_cast<int>(fracAcc_);
        fracAcc_ -= static_cast<double>(n);
        if (n < 1) n = 1;
        // Cap pathological spikes (e.g. 2× over large buffers).
        const int cap = outFrames * 3;
        if (n > cap) n = cap;
        return n;
    }

    /**
     * [in] interleaved, [inFrames] samples/channel; [out] interleaved [outFrames].
     * When inactive, requires inFrames == outFrames (memcpy/resample-copy).
     */
    void Process(const float* in, int inFrames, float* out, int outFrames, int channels) {
        if (outFrames <= 0 || channels <= 0) return;
        if (!active_ || inFrames <= 0) {
            // Passthrough / zero-pad.
            const int n = std::min(inFrames, outFrames);
            const size_t copy = static_cast<size_t>(n) * static_cast<size_t>(channels) * sizeof(float);
            if (n > 0) {
                if (in != out) std::memcpy(out, in, copy);
            }
            if (outFrames > n) {
                std::memset(out + n * channels, 0,
                            static_cast<size_t>(outFrames - n) * channels * sizeof(float));
            }
            return;
        }

#if defined(TF_HAVE_STRETCH)
        if (std::max(inFrames, outFrames) > static_cast<int>(planarIn_[0].size())) { std::memset(out, 0, static_cast<size_t>(outFrames) * channels * sizeof(float)); return; }
        Deinterleave(in, inFrames, channels);
        float* inPtrs[2] = { planarIn_[0].data(), planarIn_[1].data() };
        float* outPtrs[2] = { planarOut_[0].data(), planarOut_[1].data() };
        // Silence unused second channel for mono.
        if (channels_ == 1) {
            stretch_.process(inPtrs, inFrames, outPtrs, outFrames);
            for (int i = 0; i < outFrames; ++i) {
                out[i * channels] = planarOut_[0][static_cast<size_t>(i)];
            }
        } else {
            stretch_.process(inPtrs, inFrames, outPtrs, outFrames);
            for (int i = 0; i < outFrames; ++i) {
                out[i * channels + 0] = planarOut_[0][static_cast<size_t>(i)];
                out[i * channels + 1] = planarOut_[1][static_cast<size_t>(i)];
                for (int c = 2; c < channels; ++c) {
                    out[i * channels + c] = 0.f;
                }
            }
        }
#else
        // Fallback without library: linear resample for tempo only (pitch shifts with rate).
        // Not pitch-locked — only used if TF_HAVE_STRETCH is off.
        for (int i = 0; i < outFrames; ++i) {
            const float srcPos = static_cast<float>(i) * (static_cast<float>(inFrames) /
                                                          static_cast<float>(outFrames));
            int i0 = static_cast<int>(srcPos);
            int i1 = i0 + 1;
            float t = srcPos - static_cast<float>(i0);
            if (i0 >= inFrames) i0 = inFrames - 1;
            if (i1 >= inFrames) i1 = inFrames - 1;
            if (i0 < 0) i0 = 0;
            if (i1 < 0) i1 = 0;
            for (int c = 0; c < channels; ++c) {
                const float a = in[i0 * channels + c];
                const float b = in[i1 * channels + c];
                out[i * channels + c] = a + (b - a) * t;
            }
        }
#endif
    }

private:
    static float Clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static bool NeedsStretch(const StretchParams& p) {
        if (std::fabs(p.tempoRatio - 1.f) > 0.001f) return true;
        if (std::fabs(p.pitchSemitones) > 0.01f) return true;
        if (std::fabs(p.pitchCents) > 0.5f) return true;
        return false;
    }

    void EnsurePlanar(int frames) {
        for (int c = 0; c < 2; ++c) {
            if (static_cast<int>(planarIn_[c].size()) < frames) {
                planarIn_[c].assign(static_cast<size_t>(frames) * 2u, 0.f);
            }
            if (static_cast<int>(planarOut_[c].size()) < frames) {
                planarOut_[c].assign(static_cast<size_t>(frames) * 2u, 0.f);
            }
        }
    }

    void Deinterleave(const float* in, int frames, int channels) {
        for (int i = 0; i < frames; ++i) {
            planarIn_[0][static_cast<size_t>(i)] = in[i * channels + 0];
            if (channels_ > 1) {
                planarIn_[1][static_cast<size_t>(i)] =
                    channels > 1 ? in[i * channels + 1] : in[i * channels + 0];
            }
        }
    }

    StretchParams params_{};
    int sampleRate_ = 0;
    int channels_ = 2;
    bool configured_ = false;
    bool active_ = false;
    double fracAcc_ = 0.0;
    std::vector<float> planarIn_[2];
    std::vector<float> planarOut_[2];
#if defined(TF_HAVE_STRETCH)
    signalsmith::stretch::SignalsmithStretch<float> stretch_;
#endif
};

}  // namespace trackforge
