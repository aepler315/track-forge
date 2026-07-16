#include "dsp_bus.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace trackforge {
namespace {

constexpr float kSmoothTauMs = 20.f;  // §8.3 coefficient smoothing 10–30 ms

inline float FastAbs(float x) { return x < 0.f ? -x : x; }

}  // namespace

float DspBus::DbToLin(float db) {
    return std::pow(10.f, db / 20.f);
}

DspBus::DspBus() {
    // Defaults: limiter on (§8.8) — not a null-test unity chain until Configure turns it off.
    Configure(DspParams{});
}

DspBus& DspBus::Instance() {
    static DspBus bus;
    return bus;
}

void DspBus::Configure(const DspParams& params) {
    params_ = params;
    if (params_.sampleRate <= 0) params_.sampleRate = 48000;
    if (params_.eqBandCount < 0) params_.eqBandCount = 0;
    if (params_.eqBandCount > DspParams::kMaxEqBands) {
        params_.eqBandCount = DspParams::kMaxEqBands;
    }

    // Combined pre-EQ linear gain: trim → RG+preamp → (clip scale folded into gain).
    float g = DbToLin(params_.trimDb) * DbToLin(params_.rgGainDb) * DbToLin(params_.rgPreampDb) *
              params_.masterVolume;
    if (params_.clipProtection && params_.rgPeak > 0.f && g * params_.rgPeak > 1.f) {
        g = 1.f / params_.rgPeak;
    }
    targetGain_ = g;
    eqPreampLin_ = params_.eqEnabled ? DbToLin(params_.eqPreampDb) : 1.f;
    limCeilingLin_ = DbToLin(params_.limiterCeilingDb);

    RebuildEq();
    stretch_.Configure(params_.stretch, params_.sampleRate, 2);
    reverb_.Configure(params_.reverb, params_.sampleRate);
    RebuildLimiterDelay();

    unity_ = IsUnity();
    if (unity_) {
        smoothGain_ = 1.f;
        limGain_ = 1.f;
        limEnv_ = 0.f;
    }
}

void DspBus::SetSampleRate(int sampleRate) {
    if (sampleRate <= 0) return;
    if (params_.sampleRate == sampleRate) return;
    params_.sampleRate = sampleRate;
    RebuildEq();
    stretch_.SetSampleRate(sampleRate);
    reverb_.SetSampleRate(sampleRate);
    RebuildLimiterDelay();
}

int DspBus::SourceFramesFor(int outFrames) {
    return stretch_.SourceFramesFor(outFrames);
}

bool DspBus::IsUnity() const {
    if (std::fabs(params_.trimDb) > 1e-6f) return false;
    if (std::fabs(params_.rgGainDb) > 1e-6f) return false;
    if (std::fabs(params_.rgPreampDb) > 1e-6f) return false;
    if (std::fabs(params_.masterVolume - 1.f) > 1e-6f) return false;
    if (stretch_.IsActive()) return false;
    if (params_.eqEnabled) {
        if (std::fabs(params_.eqPreampDb) > 1e-6f) return false;
        for (int i = 0; i < params_.eqBandCount; ++i) {
            const auto& b = params_.eqBands[i];
            if (!b.enabled || b.type == EqBandType::Bypass) continue;
            // Any non-bypass enabled band can alter the signal (peak at 0 dB is identity,
            // but shelves/LP/HP/notch are not).
            if (b.type == EqBandType::Peak && std::fabs(b.gainDb) <= 1e-6f) continue;
            return false;
        }
    }
    if (params_.reverb.enabled && params_.reverb.wet > 1e-6f) return false;
    if (params_.mono) return false;
    if (std::fabs(params_.balance) > 1e-6f) return false;
    if (std::fabs(params_.width - 1.f) > 1e-6f) return false;
    // Limiter and dither: treat as non-unity when enabled so null tests can disable them.
    if (params_.limiterOn) return false;
    if (params_.ditherOn && params_.outputBitDepth == 16) return false;
    return true;
}

void DspBus::RebuildEq() {
    activeEqBands_ = 0;
    if (!params_.eqEnabled) {
        for (int i = 0; i < DspParams::kMaxEqBands; ++i) {
            eqL_[i].setBypass();
            eqR_[i].setBypass();
            eqL_[i].reset();
            eqR_[i].reset();
        }
        return;
    }
    const double sr = static_cast<double>(params_.sampleRate);
    int n = 0;
    for (int i = 0; i < params_.eqBandCount; ++i) {
        EqBandParams band = params_.eqBands[i];
        if (!band.enabled || band.type == EqBandType::Bypass) continue;
        eqL_[n].design(band, sr);
        eqR_[n].design(band, sr);
        eqL_[n].reset();
        eqR_[n].reset();
        ++n;
    }
    for (int i = n; i < DspParams::kMaxEqBands; ++i) {
        eqL_[i].setBypass();
        eqR_[i].setBypass();
    }
    activeEqBands_ = n;
}

void DspBus::RebuildLimiterDelay() {
    const int sr = params_.sampleRate > 0 ? params_.sampleRate : 48000;
    int frames = static_cast<int>(params_.limiterLookaheadMs * 0.001f * static_cast<float>(sr) + 0.5f);
    if (frames < 1) frames = 1;
    if (frames > sr / 10) frames = sr / 10;  // cap 100 ms
    if (frames != limDelayFrames_ || limDelay_.empty()) {
        limDelayFrames_ = frames;
        // Stereo delay capacity (worst case); mono uses first half.
        limDelay_.assign(static_cast<size_t>(frames) * 2u, 0.f);
        limWrite_ = 0;
        limEnv_ = 0.f;
        limGain_ = 1.f;
    }
    limCeilingLin_ = DbToLin(params_.limiterCeilingDb);
}

void DspBus::Process(const float* in, int inFrames, float* out, int outFrames, int channels) {
    if (outFrames <= 0 || channels <= 0) return;

    if (unity_ && inFrames == outFrames) {
        const size_t samples = static_cast<size_t>(outFrames) * static_cast<size_t>(channels);
        if (in != out) std::memcpy(out, in, samples * sizeof(float));
        return;
    }

    // --- trim / RG / master (smoothed) on the *source* stream, then stretch ---
    const float sr = static_cast<float>(params_.sampleRate > 0 ? params_.sampleRate : 48000);
    const float smooth = 1.f - std::exp(-1.f / (0.001f * kSmoothTauMs * sr));
    const int srcFrames = inFrames > 0 ? inFrames : outFrames;
    const size_t srcSamples = static_cast<size_t>(srcFrames) * static_cast<size_t>(channels);
    if (stretchWork_.size() < srcSamples) {
        stretchWork_.assign(srcSamples * 2u, 0.f);
    }
    if (in != nullptr && srcFrames > 0) {
        std::memcpy(stretchWork_.data(), in, srcSamples * sizeof(float));
    } else {
        std::memset(stretchWork_.data(), 0, srcSamples * sizeof(float));
    }

    for (int i = 0; i < srcFrames; ++i) {
        smoothGain_ += (targetGain_ - smoothGain_) * smooth;
        const float g = smoothGain_;
        if (channels == 1) {
            stretchWork_[static_cast<size_t>(i)] *= g;
        } else {
            stretchWork_[static_cast<size_t>(i * channels + 0)] *= g;
            stretchWork_[static_cast<size_t>(i * channels + 1)] *= g;
            for (int c = 2; c < channels; ++c) {
                stretchWork_[static_cast<size_t>(i * channels + c)] *= g;
            }
        }
    }

    // stretch → out (or copy when inactive)
    if (stretch_.IsActive()) {
        stretch_.Process(stretchWork_.data(), srcFrames, out, outFrames, channels);
    } else {
        const int n = std::min(srcFrames, outFrames);
        const size_t copy = static_cast<size_t>(n) * static_cast<size_t>(channels) * sizeof(float);
        std::memcpy(out, stretchWork_.data(), copy);
        if (outFrames > n) {
            std::memset(out + n * channels, 0,
                        static_cast<size_t>(outFrames - n) * channels * sizeof(float));
        }
    }

    ProcessPostStretch(out, outFrames, channels);
}

void DspBus::ProcessPostStretch(float* io, int frames, int channels) {
    // EQ
    const bool doEq = params_.eqEnabled && activeEqBands_ > 0;
    const float eqPre = eqPreampLin_;
    if (doEq) {
        for (int i = 0; i < frames; ++i) {
            if (channels == 1) {
                float s = io[i] * eqPre;
                for (int b = 0; b < activeEqBands_; ++b) s = eqL_[b].process(s);
                io[i] = s;
            } else {
                float L = io[i * channels + 0] * eqPre;
                float R = io[i * channels + 1] * eqPre;
                for (int b = 0; b < activeEqBands_; ++b) {
                    L = eqL_[b].process(L);
                    R = eqR_[b].process(R);
                }
                io[i * channels + 0] = L;
                io[i * channels + 1] = R;
            }
        }
    }

    // Reverb after EQ, before spatial.
    if (reverb_.IsActive()) {
        reverb_.Process(io, frames, channels);
    }

    // Spatial from output profile.
    if (channels >= 2 && (params_.mono || std::fabs(params_.balance) > 1e-6f ||
                          std::fabs(params_.width - 1.f) > 1e-6f)) {
        const float bal = params_.balance < -1.f ? -1.f : (params_.balance > 1.f ? 1.f : params_.balance);
        const float pan = (bal + 1.f) * 0.7853981633974483f;
        const float panL = std::cos(pan);
        const float panR = std::sin(pan);
        const float w = params_.width < 0.f ? 0.f : (params_.width > 2.f ? 2.f : params_.width);
        for (int i = 0; i < frames; ++i) {
            float L = io[i * channels + 0];
            float R = io[i * channels + 1];
            if (params_.mono) {
                const float m = 0.5f * (L + R);
                L = R = m;
            } else if (std::fabs(w - 1.f) > 1e-6f) {
                const float m = 0.5f * (L + R);
                const float s = 0.5f * (L - R) * w;
                L = m + s;
                R = m - s;
            }
            io[i * channels + 0] = L * panL;
            io[i * channels + 1] = R * panR;
        }
    }

    if (params_.limiterOn) {
        ProcessLimiter(io, frames, channels);
    }

    if (params_.ditherOn && params_.outputBitDepth == 16) {
        ProcessDither(io, frames, channels);
    }
}

void DspBus::ProcessLimiter(float* io, int frames, int channels) {
    if (limDelayFrames_ <= 0 || limDelay_.empty()) return;
    const int delay = limDelayFrames_;
    const size_t cap = static_cast<size_t>(delay);
    // Envelope time constants (~1 ms attack, ~50 ms release of gain reduction).
    const float sr = static_cast<float>(params_.sampleRate > 0 ? params_.sampleRate : 48000);
    const float atk = 1.f - std::exp(-1.f / (0.001f * sr));
    const float rel = 1.f - std::exp(-1.f / (0.050f * sr));
    const float ceiling = limCeilingLin_ > 1e-6f ? limCeilingLin_ : 1.f;

    for (int i = 0; i < frames; ++i) {
        // Peak of current input frame.
        float peak = 0.f;
        if (channels == 1) {
            peak = FastAbs(io[i]);
        } else {
            peak = std::max(FastAbs(io[i * channels]), FastAbs(io[i * channels + 1]));
        }
        // Envelope.
        if (peak > limEnv_) limEnv_ += (peak - limEnv_) * atk;
        else limEnv_ += (peak - limEnv_) * rel;

        // Desired gain so delayed signal stays under ceiling.
        float desired = 1.f;
        if (limEnv_ > ceiling) desired = ceiling / limEnv_;
        // Smooth GR.
        if (desired < limGain_) limGain_ += (desired - limGain_) * atk;
        else limGain_ += (desired - limGain_) * rel;

        // Read delayed sample, write current.
        const int read = limWrite_;
        if (channels == 1) {
            const float delayed = limDelay_[static_cast<size_t>(read)];
            limDelay_[static_cast<size_t>(read)] = io[i];
            io[i] = delayed * limGain_;
        } else {
            const size_t base = static_cast<size_t>(read) * 2u;
            const float dL = limDelay_[base];
            const float dR = limDelay_[base + 1];
            limDelay_[base] = io[i * channels];
            limDelay_[base + 1] = io[i * channels + 1];
            io[i * channels] = dL * limGain_;
            io[i * channels + 1] = dR * limGain_;
            for (int c = 2; c < channels; ++c) {
                io[i * channels + c] *= limGain_;
            }
        }
        limWrite_ = (limWrite_ + 1) % delay;
        (void)cap;
    }
}

void DspBus::ProcessDither(float* io, int frames, int channels) {
    // TPDF: two uniform randoms in [-0.5, 0.5] → triangular pdf over [-1, 1],
    // scaled to 1 LSB of 16-bit, then quantize.
    constexpr float kLsb = 1.f / 32768.f;
    const size_t n = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    for (size_t i = 0; i < n; ++i) {
        // xorshift32
        uint32_t x = rng_;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        rng_ = x;
        const float u1 = static_cast<float>(x & 0xFFFFu) / 65536.f - 0.5f;
        x = rng_;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        rng_ = x;
        const float u2 = static_cast<float>(x & 0xFFFFu) / 65536.f - 0.5f;
        const float tpdf = (u1 + u2) * kLsb;
        float s = io[i] + tpdf;
        // Quantize to 16-bit levels, keep as float for Oboe.
        s = std::floor(s * 32768.f + 0.5f) * kLsb;
        // Clip to 16-bit full scale.
        if (s > 1.f) s = 1.f;
        if (s < -1.f) s = -1.f;
        io[i] = s;
    }
}

// --- Free functions ----------------------------------------------------------

void DspProcessUnity(const float* in, float* out, int frames, int channels) {
    if (frames <= 0 || channels <= 0) return;
    if (in == out) return;
    const size_t samples = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    std::memcpy(out, in, samples * sizeof(float));
}

void DspProcessBus(const float* in, float* out, int frames, int channels) {
    DspBus::Instance().Process(in, frames, out, frames, channels);
}

void DspProcessBus(const float* in, int inFrames, float* out, int outFrames, int channels) {
    DspBus::Instance().Process(in, inFrames, out, outFrames, channels);
}

int DspSourceFramesFor(int outFrames) {
    return DspBus::Instance().SourceFramesFor(outFrames);
}

void DspConfigure(const DspParams& params) {
    DspBus::Instance().Configure(params);
}

void DspSetSampleRate(int sampleRate) {
    DspBus::Instance().SetSampleRate(sampleRate);
}

bool DspIsUnity() {
    return DspBus::Instance().IsUnity();
}

}  // namespace trackforge
