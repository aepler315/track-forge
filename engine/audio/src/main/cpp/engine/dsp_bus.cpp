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
    stretchWork_.resize(4096);
    ApplyConfig(DspParams{});
}

DspBus& DspBus::Instance() {
    static DspBus bus;
    return bus;
}

void DspBus::Configure(const DspParams& params) { pending_.Publish(params); }

void DspBus::ApplyPending() {
    if (discontinuity_.exchange(false, std::memory_order_acq_rel)) {
        stretch_.Reset();
        std::fill(limDelay_.begin(), limDelay_.end(), 0.f);
        limWrite_ = 0; limEnv_ = 0; limGain_ = 1;
        reverb_.ClearState();
        for (int i=0; i<DspParams::kMaxEqBands; ++i) { eqL_[i].reset(); eqR_[i].reset(); }
    }
    DspParams next;
    if (pending_.Consume(next)) {
        // Actual stream rate and fixed lookahead capacity are owned off callback.
        next.sampleRate = params_.sampleRate;
        next.limiterLookaheadMs = params_.limiterLookaheadMs;
        ApplyConfig(next);
    }
    Overlay nextOverlay{};
    if (overlay_.Consume(nextOverlay)) ApplyOverlay(nextOverlay.iso, nextOverlay.on, nextOverlay.bpm, nextOverlay.num, nextOverlay.den, nextOverlay.offset, nextOverlay.gain, nextOverlay.beats);
}

void DspBus::ApplyConfig(const DspParams& params) {
    // Practice overlay is owned by SetPracticeOverlay — don't let a DSP snapshot wipe it.
    const int iso = params_.channelIso;
    const bool metroOn = params_.metroOn;
    const float metroBpm = params_.metroBpm;
    const int metroNum = params_.metroNum;
    const int metroDen = params_.metroDen;
    const int64_t metroOffsetMs = params_.metroOffsetMs;
    const float metroGain = params_.metroGain;
    params_ = params;
    params_.channelIso = iso;
    params_.metroOn = metroOn;
    params_.metroBpm = metroBpm;
    params_.metroNum = metroNum;
    params_.metroDen = metroDen;
    params_.metroOffsetMs = metroOffsetMs;
    params_.metroGain = metroGain;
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

    unity_ = CalculateUnity();
    publishedUnity_.store(unity_, std::memory_order_release);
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
    ApplyPending();
    return stretch_.SourceFramesFor(outFrames);
}

void DspBus::SetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                                int64_t offsetMs, float gain, int countInBeats) {
    overlay_.Publish({channelIso, metroOn, bpm, num, den, offsetMs, gain, countInBeats});
}

void DspBus::ApplyOverlay(int channelIso, bool metroOn, float bpm, int num, int den, int64_t offsetMs, float gain, int countInBeats) {
    params_.channelIso = channelIso < 0 ? 0 : (channelIso > 2 ? 2 : channelIso);
    params_.metroOn = metroOn;
    params_.metroBpm = bpm > 1.f ? bpm : 120.f;
    params_.metroNum = num > 0 ? num : 4;
    params_.metroDen = den > 0 ? den : 4;
    params_.metroOffsetMs = offsetMs < 0 ? 0 : offsetMs;
    params_.metroGain = gain < 0.f ? 0.f : (gain > 1.f ? 1.f : gain);
    params_.countInBeats = countInBeats < 0 ? 0 : countInBeats;
    if (countInBeats > 0) {
        count_in_beats_left_ = countInBeats;
        count_in_playhead_ms_ = 0;
        last_count_in_beat_ = -1;
    } else {
        count_in_beats_left_ = 0;
    }
    unity_ = CalculateUnity();
    publishedUnity_.store(unity_, std::memory_order_release);
    publishedCountIn_.store(count_in_beats_left_ > 0, std::memory_order_release);
}

void DspBus::SetSourceTimeMs(int64_t sourceMs) {
    source_time_ms_ = sourceMs < 0 ? 0 : sourceMs;
}

bool DspBus::CountInActive() const {
    return publishedCountIn_.load(std::memory_order_acquire);
}

bool DspBus::IsUnity() const { return publishedUnity_.load(std::memory_order_acquire); }

bool DspBus::CalculateUnity() const {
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
    if (params_.channelIso != 0) return false;
    if (params_.metroOn || count_in_beats_left_ > 0) return false;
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
    publishedCountIn_.store(count_in_beats_left_ > 0, std::memory_order_release);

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
        std::memset(out, 0, static_cast<size_t>(outFrames) * channels * sizeof(float));
        return;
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

    // Spatial from output profile + channel isolation (§11).
    if (channels >= 2 && (params_.mono || std::fabs(params_.balance) > 1e-6f ||
                          std::fabs(params_.width - 1.f) > 1e-6f ||
                          params_.channelIso != 0)) {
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
            if (params_.channelIso == 1) R = 0.f;
            if (params_.channelIso == 2) L = 0.f;
            io[i * channels + 0] = L * panL;
            io[i * channels + 1] = R * panR;
        }
    }

    const bool countIn = count_in_beats_left_ > 0;
    if (params_.metroOn || countIn) {
        const int64_t t0 = countIn ? count_in_playhead_ms_ : source_time_ms_;
        MixMetronome(io, frames, channels, t0, countIn);
        if (countIn) {
            const int sr = params_.sampleRate > 0 ? params_.sampleRate : 48000;
            count_in_playhead_ms_ += (static_cast<int64_t>(frames) * 1000) / sr;
        }
    }

    if (params_.limiterOn) {
        ProcessLimiter(io, frames, channels);
    }

    if (params_.ditherOn && params_.outputBitDepth == 16) {
        ProcessDither(io, frames, channels);
    }
}

void DspBus::MixMetronome(float* io, int frames, int channels, int64_t sourceStartMs, bool countIn) {
    if (frames <= 0 || channels <= 0) return;
    const int sr = params_.sampleRate > 0 ? params_.sampleRate : 48000;
    const float bpm = params_.metroBpm > 1.f ? params_.metroBpm : 120.f;
    const float beatMs = 60000.f / bpm;
    const int num = params_.metroNum > 0 ? params_.metroNum : 4;
    const float gain = params_.metroGain;
    const float clickMs = 8.f;
    const float twoPi = 6.28318530718f;
    for (int i = 0; i < frames; ++i) {
        const float tMs = static_cast<float>(sourceStartMs) + (1000.f * static_cast<float>(i) / static_cast<float>(sr));
        const float shifted = tMs - static_cast<float>(params_.metroOffsetMs);
        if (shifted < 0.f) continue;
        const int beat = static_cast<int>(shifted / beatMs);
        const float phaseMs = shifted - static_cast<float>(beat) * beatMs;
        if (countIn && beat != last_count_in_beat_ && beat >= 0) {
            if (last_count_in_beat_ >= 0 && count_in_beats_left_ > 0) {
                --count_in_beats_left_;
            }
            last_count_in_beat_ = beat;
        }
        if (phaseMs < 0.f || phaseMs > clickMs) continue;
        const bool accent = (beat % num) == 0;
        const float hz = accent ? 2000.f : 1000.f;
        const float amp = gain * (accent ? 1.f : 0.55f) * (1.f - phaseMs / clickMs);
        const float s = amp * std::sin(twoPi * hz * (phaseMs * 0.001f));
        for (int c = 0; c < channels; ++c) {
            io[i * channels + c] += s;
        }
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

void DspSetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                           int64_t offsetMs, float gain, int countInBeats) {
    DspBus::Instance().SetPracticeOverlay(channelIso, metroOn, bpm, num, den, offsetMs, gain, countInBeats);
}

void DspSetSourceTimeMs(int64_t sourceMs) {
    DspBus::Instance().SetSourceTimeMs(sourceMs);
}

bool DspCountInActive() {
    return DspBus::Instance().CountInActive();
}

}  // namespace trackforge
