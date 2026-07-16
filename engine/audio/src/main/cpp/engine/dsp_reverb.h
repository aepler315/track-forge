#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace trackforge {

/**
 * Stereo plate-style reverb for the §8.1 bus (post-EQ, pre-spatial).
 *
 * Topology (Dattorro-inspired, fixed max buffers for RT safety):
 *   mono mid → pre-delay → input diffusion (allpass chain) → dual tank
 *   with damping LPFs → multi-tap stereo out → wet high-pass → wet/dry mix.
 *
 * Configure may allocate; Process never does.
 */
struct ReverbParams {
    bool enabled = false;
    float decaySec = 1.5f;      // 0.1 … 10
    float preDelayMs = 20.f;    // 0 … 200
    float damping = 0.5f;       // 0 … 1 (HF absorb in tank)
    float diffusion = 0.7f;     // 0 … 1 (input allpass feedback)
    float wet = 0.25f;          // 0 … 1 wet amount
    float dry = 1.f;            // 0 … 1 dry amount
    float wetLowCutHz = 80.f;   // 20 … 1000 wet-only HPF
};

class PlateReverb {
public:
    void Configure(const ReverbParams& p, int sampleRate) {
        params_ = p;
        if (sampleRate <= 0) sampleRate = 48000;
        if (sampleRate != sampleRate_) {
            sampleRate_ = sampleRate;
            AllocBuffers();
        }
        ClampParams();
        RebuildCoeffs();
        if (!params_.enabled) {
            ClearState();
        }
    }

    void SetSampleRate(int sampleRate) {
        if (sampleRate <= 0 || sampleRate == sampleRate_) return;
        sampleRate_ = sampleRate;
        AllocBuffers();
        RebuildCoeffs();
        ClearState();
    }

    void ClearState() {
        std::fill(predelay_.begin(), predelay_.end(), 0.f);
        std::fill(diff1_.begin(), diff1_.end(), 0.f);
        std::fill(diff2_.begin(), diff2_.end(), 0.f);
        std::fill(diff3_.begin(), diff3_.end(), 0.f);
        std::fill(diff4_.begin(), diff4_.end(), 0.f);
        std::fill(tankA_.begin(), tankA_.end(), 0.f);
        std::fill(tankB_.begin(), tankB_.end(), 0.f);
        preW_ = diff1W_ = diff2W_ = diff3W_ = diff4W_ = tankAW_ = tankBW_ = 0;
        dampA_ = dampB_ = 0.f;
        hpZ1_ = 0.f;
    }

    /** In-place stereo (or mono-as-L). frames > 0, channels >= 1. */
    void Process(float* io, int frames, int channels) {
        if (!params_.enabled || frames <= 0 || channels <= 0) return;
        if (predelay_.empty()) return;

        const float wet = wetLin_;
        const float dry = dryLin_;
        const float g = feedback_;
        const float damp = dampCoeff_;
        const float diff = diffusion_;

        for (int i = 0; i < frames; ++i) {
            float L = io[i * channels + 0];
            float R = channels > 1 ? io[i * channels + 1] : L;
            const float dryL = L;
            const float dryR = R;
            const float mono = 0.5f * (L + R);

            // --- pre-delay ---
            float x = Read(predelay_, preW_, preDelaySamples_);
            Write(predelay_, preW_, mono);
            preW_ = (preW_ + 1) % static_cast<int>(predelay_.size());

            // --- input diffusion (series allpass) ---
            x = Allpass(diff1_, diff1W_, diff1Len_, x, diff);
            x = Allpass(diff2_, diff2W_, diff2Len_, x, diff);
            x = Allpass(diff3_, diff3W_, diff3Len_, x, diff);
            x = Allpass(diff4_, diff4W_, diff4Len_, x, diff);

            // --- tank (cross-coupled comb-like with damping) ---
            float ta = Read(tankA_, tankAW_, tankALen_);
            float tb = Read(tankB_, tankBW_, tankBLen_);
            dampA_ = dampA_ * damp + ta * (1.f - damp);
            dampB_ = dampB_ * damp + tb * (1.f - damp);
            Write(tankA_, tankAW_, x + dampB_ * g);
            Write(tankB_, tankBW_, x + dampA_ * g);
            tankAW_ = (tankAW_ + 1) % static_cast<int>(tankA_.size());
            tankBW_ = (tankBW_ + 1) % static_cast<int>(tankB_.size());

            // Multi-tap stereo image
            float wetL = 0.6f * dampA_ + 0.4f * Read(tankB_, tankBW_, tankBLen_ / 3);
            float wetR = 0.6f * dampB_ + 0.4f * Read(tankA_, tankAW_, tankALen_ / 3);

            // Wet high-pass (one-pole)
            const float hpIn = 0.5f * (wetL + wetR);
            hpZ1_ = hpCoeff_ * (hpZ1_ + hpIn - hpPrev_);
            hpPrev_ = hpIn;
            const float hp = hpZ1_;
            // Blend HP into stereo wet (keeps some width)
            wetL = wetL * 0.35f + hp * 0.65f;
            wetR = wetR * 0.35f + hp * 0.65f;

            L = dryL * dry + wetL * wet;
            R = dryR * dry + wetR * wet;
            io[i * channels + 0] = L;
            if (channels > 1) io[i * channels + 1] = R;
            for (int c = 2; c < channels; ++c) {
                io[i * channels + c] = io[i * channels + c] * dry;
            }
        }
    }

    bool IsActive() const {
        return params_.enabled && (wetLin_ > 1e-6f);
    }

private:
    static float Clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    void ClampParams() {
        params_.decaySec = Clamp(params_.decaySec, 0.1f, 10.f);
        params_.preDelayMs = Clamp(params_.preDelayMs, 0.f, 200.f);
        params_.damping = Clamp(params_.damping, 0.f, 1.f);
        params_.diffusion = Clamp(params_.diffusion, 0.f, 0.95f);
        params_.wet = Clamp(params_.wet, 0.f, 1.f);
        params_.dry = Clamp(params_.dry, 0.f, 1.f);
        params_.wetLowCutHz = Clamp(params_.wetLowCutHz, 20.f, 1000.f);
    }

    void AllocBuffers() {
        const int sr = sampleRate_ > 0 ? sampleRate_ : 48000;
        // Capacity for max pre-delay 200 ms + tank ~150 ms at this rate.
        const int maxPre = std::max(1, static_cast<int>(0.200f * sr) + 1);
        const int maxTank = std::max(64, static_cast<int>(0.160f * sr) + 1);
        const int maxDiff = std::max(16, static_cast<int>(0.020f * sr) + 1);
        Resize(predelay_, maxPre);
        Resize(diff1_, maxDiff);
        Resize(diff2_, maxDiff);
        Resize(diff3_, maxDiff);
        Resize(diff4_, maxDiff);
        Resize(tankA_, maxTank);
        Resize(tankB_, maxTank);
        ClearState();
    }

    static void Resize(std::vector<float>& v, int n) {
        if (static_cast<int>(v.size()) != n) {
            v.assign(static_cast<size_t>(n), 0.f);
        }
    }

    void RebuildCoeffs() {
        const int sr = sampleRate_ > 0 ? sampleRate_ : 48000;
        preDelaySamples_ = static_cast<int>(params_.preDelayMs * 0.001f * sr + 0.5f);
        preDelaySamples_ = std::clamp(preDelaySamples_, 0, static_cast<int>(predelay_.size()) - 1);

        // Fixed relative lengths (prime-ish ratios) scaled to rate.
        auto len = [sr](float ms, int maxLen) {
            int n = static_cast<int>(ms * 0.001f * sr + 0.5f);
            if (n < 2) n = 2;
            if (n >= maxLen) n = maxLen - 1;
            return n;
        };
        diff1Len_ = len(4.771f, static_cast<int>(diff1_.size()));
        diff2Len_ = len(3.595f, static_cast<int>(diff2_.size()));
        diff3Len_ = len(12.73f, static_cast<int>(diff3_.size()));
        diff4Len_ = len(9.307f, static_cast<int>(diff4_.size()));
        tankALen_ = len(141.7f, static_cast<int>(tankA_.size()));
        tankBLen_ = len(149.1f, static_cast<int>(tankB_.size()));

        // Map decay seconds → feedback (rough RT60).
        // comb feedback ≈ 10^(-3 * delaySec / decaySec)
        const float delaySec = static_cast<float>(tankALen_) / static_cast<float>(sr);
        feedback_ = std::pow(10.f, -3.f * delaySec / params_.decaySec);
        feedback_ = Clamp(feedback_, 0.f, 0.98f);

        // damping 0 = bright (little absorb), 1 = dark
        dampCoeff_ = Clamp(0.05f + params_.damping * 0.9f, 0.05f, 0.98f);
        diffusion_ = params_.diffusion;

        wetLin_ = params_.wet;
        dryLin_ = params_.dry;

        // One-pole HPF coefficient for wet low-cut.
        const float fc = params_.wetLowCutHz;
        const float x = std::exp(-2.f * 3.14159265f * fc / static_cast<float>(sr));
        hpCoeff_ = Clamp(x, 0.f, 0.9999f);
    }

    static float Read(const std::vector<float>& buf, int write, int delaySamples) {
        const int n = static_cast<int>(buf.size());
        if (n <= 0) return 0.f;
        int idx = write - delaySamples;
        while (idx < 0) idx += n;
        return buf[static_cast<size_t>(idx % n)];
    }

    static void Write(std::vector<float>& buf, int write, float v) {
        if (buf.empty()) return;
        buf[static_cast<size_t>(write % static_cast<int>(buf.size()))] = v;
    }

    float Allpass(std::vector<float>& buf, int& write, int delay, float in, float g) {
        const float delayed = Read(buf, write, delay);
        const float y = -g * in + delayed;
        Write(buf, write, in + g * delayed);
        write = (write + 1) % static_cast<int>(buf.size());
        return y;
    }

    ReverbParams params_{};
    int sampleRate_ = 0;

    std::vector<float> predelay_;
    std::vector<float> diff1_, diff2_, diff3_, diff4_;
    std::vector<float> tankA_, tankB_;
    int preW_ = 0, diff1W_ = 0, diff2W_ = 0, diff3W_ = 0, diff4W_ = 0;
    int tankAW_ = 0, tankBW_ = 0;
    int preDelaySamples_ = 0;
    int diff1Len_ = 2, diff2Len_ = 2, diff3Len_ = 2, diff4Len_ = 2;
    int tankALen_ = 2, tankBLen_ = 2;
    float feedback_ = 0.7f;
    float dampCoeff_ = 0.5f;
    float diffusion_ = 0.7f;
    float wetLin_ = 0.f;
    float dryLin_ = 1.f;
    float dampA_ = 0.f, dampB_ = 0.f;
    float hpCoeff_ = 0.f;
    float hpZ1_ = 0.f;
    float hpPrev_ = 0.f;
};

}  // namespace trackforge
