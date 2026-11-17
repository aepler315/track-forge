#pragma once

#include "dsp_biquad.h"
#include "dsp_ramp.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace trackforge {

/**
 * Reverb parameters in physical units (§12, R12-07).
 *
 * Damping is an HF cutoff in Hz. Hosts that still store the legacy 0–1 value
 * pass dampingHz ≤ 0 and it migrates as fc = 20 kHz × 0.05^damping (R12-07).
 * Defaults are the Room preset (§12 table).
 */
struct ReverbParams {
    bool enabled = false;
    float decaySec = 0.45f;     // RT60 at 1 kHz, 0.1 … 10 s
    float size = 0.5f;          // 0.3 … 1.5, scales every diffuser and tank length
    float preDelayMs = 8.f;     // 0 … 200
    float damping = 0.5f;       // legacy 0 … 1, used only when dampingHz ≤ 0
    float dampingHz = 3900.f;   // 1 … 20 kHz HF cutoff in the tank
    float diffusion = 0.55f;    // 0 … 1 → input diffusion up to 0.75 / 0.625
    float wet = 0.18f;          // linear 0 … 1
    float dry = 1.f;            // linear 0 … 1
    float wetLowCutHz = 100.f;  // 20 … 1000, 2nd-order Butterworth HPF on the wet path
};

/**
 * Dattorro (1997) plate reverb for the shared §8.1 chain (post-EQ, pre-spatial).
 *
 *   mono in → pre-delay → input bandwidth LPF (18 kHz) → 4 input allpass
 *   diffusers (142/107/379/277) → figure-8 tank: per half a modulated allpass
 *   (672/908, ±0.54 ms at 1 Hz), delay (4453/4217), damping LPF, decay, allpass
 *   (1800/2656), delay (3720/3163), decay → 7 output taps per side → wet
 *   Butterworth low-cut → wet/dry sum.
 *
 * Lengths are defined at 29,761 Hz and scaled by round(L × size × fs / 29761)
 * (R12-08). Every buffer is allocated once, in the constructor, for size 1.5 at
 * the 192 kHz cap (R12-10): Configure, SetSampleRate and Process never allocate.
 *
 * Smoothing (§8.3 / R8.3-04): wet, dry, decay, damping and diffusion ramp over
 * 20 ms; the low-cut ramps its coefficients; a pre-delay change crossfades the
 * old and new taps over 20 ms; a size change fades the wet path out, rebuilds
 * the lengths on cleared state and fades back in. Reverb-off mutes the input and
 * keeps the tank running until the tail is below −90 dBFS; reverb-on starts
 * from cleared state. Flush() (§8.10 user jump) fades the wet path over 30 ms,
 * then clears.
 */
class PlateReverb {
public:
    static constexpr double kRefRate = 29761.0;
    static constexpr float kMaxSize = 1.5f;
    static constexpr float kMinSize = 0.3f;
    static constexpr int kMaxRate = 192000;
    static constexpr float kMaxPreDelayMs = 200.f;
    /** Mean half-loop time at size 1.0 (R12-07 T_half(1.0) ≈ 0.36 s). */
    static double HalfLoopSeconds(float size) {
        return static_cast<double>(size) * 0.5 *
               ((672.0 + 4453.0 + 1800.0 + 3720.0) + (908.0 + 4217.0 + 2656.0 + 3163.0)) / kRefRate;
    }
    /** Wet output normalization so pink-noise wet RMS ≤ dry RMS for every preset (R12-11). */
    static constexpr float kWetNorm = 0.5f;

    PlateReverb() {
        const double scale = static_cast<double>(kMaxSize) * kMaxRate / kRefRate;
        const int excursion = static_cast<int>(std::ceil(0.00054 * kMaxRate)) + 4;
        pre_.Alloc(static_cast<int>(kMaxPreDelayMs * 0.001f * kMaxRate) + 4);
        for (int i = 0; i < 4; ++i) inAp_[i].Alloc(static_cast<int>(kInDiff[i] * scale) + 4);
        modAp_[0].Alloc(static_cast<int>(672 * scale) + excursion + 4);
        modAp_[1].Alloc(static_cast<int>(908 * scale) + excursion + 4);
        delA_[0].Alloc(static_cast<int>(4453 * scale) + 4);
        delA_[1].Alloc(static_cast<int>(4217 * scale) + 4);
        ap2_[0].Alloc(static_cast<int>(1800 * scale) + 4);
        ap2_[1].Alloc(static_cast<int>(2656 * scale) + 4);
        delB_[0].Alloc(static_cast<int>(3720 * scale) + 4);
        delB_[1].Alloc(static_cast<int>(3163 * scale) + 4);
        sampleRate_ = 48000;
        fade_.Snap(1.f);
        ApplyParams(ReverbParams{}, /*snap=*/true);
    }

    void Configure(const ReverbParams& p, int sampleRate) {
        if (sampleRate > 0 && sampleRate != sampleRate_) {
            SetSampleRate(sampleRate);
        }
        ApplyParams(p, /*snap=*/false);
    }

    /** Stream rate change (§8.10 rate reopen: restarts cleared). Never allocates. */
    void SetSampleRate(int sampleRate) {
        if (sampleRate <= 0) return;
        if (sampleRate > kMaxRate) sampleRate = kMaxRate;
        if (sampleRate == sampleRate_) return;
        sampleRate_ = sampleRate;
        const ReverbParams p = params_;
        ApplyParams(p, /*snap=*/true);
        ClearState();
        if (!params_.enabled) idle_ = true;
    }

    void ClearState() {
        pre_.Clear();
        for (auto& a : inAp_) a.Clear();
        for (int h = 0; h < 2; ++h) {
            modAp_[h].Clear();
            delA_[h].Clear();
            ap2_[h].Clear();
            delB_[h].Clear();
            damp_[h] = 0.f;
        }
        bw_ = 0.f;
        hpf_.reset();
        quietFrames_ = 0;
    }

    /**
     * §8.10 Stop / rate reopen: clear everything now. A disabled reverb drops its
     * tail and hard-bypasses at once; an enabled one restarts from cleared state.
     */
    void Stop() {
        ClearState();
        fadePending_ = false;
        fade_.Snap(1.f);
        preXfade_ = 0;
        if (resizePending_) {
            resizePending_ = false;
            RebuildLengths(params_.size);
        }
        if (!params_.enabled) {
            inGain_.Snap(0.f);
            dry_.Snap(1.f);
            idle_ = true;
        } else {
            inGain_.Snap(1.f);
            dry_.Snap(params_.dry);
        }
    }

    /** §8.10 user jump / hard skip: fade the wet path over 30 ms, then clear. */
    void Flush() {
        if (idle_) return;
        BeginFade(30.f, /*resize=*/false);
    }

    /** True while the stage produces anything other than the dry signal. */
    bool IsActive() const { return !idle_; }
    /** Fully idle and every ramp settled: the stage is hard-bypassed (R8.1-06). */
    bool Idle() const { return idle_; }

    int SampleRate() const { return sampleRate_; }
    const ReverbParams& Params() const { return params_; }
    /** Current tank decay gain per pass (for tests). */
    float DecayGain() const { return decay_.target; }
    int TankLength(int half, int stage) const {
        switch (stage) {
            case 0: return lenMod_[half];
            case 1: return lenA_[half];
            case 2: return lenAp2_[half];
            default: return lenB_[half];
        }
    }

    /** In-place; stereo, or mono as channel 0. Never allocates. */
    void Process(float* io, int frames, int channels) {
        if (idle_ || frames <= 0 || channels <= 0) return;
        // 1 Hz quadrature LFO as a rotating phasor (no per-sample sin/cos);
        // renormalized once per block so its amplitude never drifts.
        const double lfoInc = 6.28318530717958647692 * 1.0 / static_cast<double>(sampleRate_);
        const float rotC = static_cast<float>(std::cos(lfoInc));
        const float rotS = static_cast<float>(std::sin(lfoInc));
        {
            const float mag = std::sqrt(lfoSin_ * lfoSin_ + lfoCos_ * lfoCos_);
            if (mag > 0.f) { lfoSin_ /= mag; lfoCos_ /= mag; } else { lfoSin_ = 0.f; lfoCos_ = 1.f; }
        }
        float blockPeak = 0.f;
        for (int i = 0; i < frames; ++i) {
            float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
            const float inL = frame[0];
            const float inR = channels > 1 ? frame[1] : inL;

            // Size change / flush fade: rebuild on cleared state at the zero point.
            const float fade = fade_.Next();
            if (fadePending_ && fade_.At(0.f)) {
                fadePending_ = false;
                if (resizePending_) {
                    resizePending_ = false;
                    RebuildLengths(params_.size);
                }
                ClearState();
                fade_.SetTarget(1.f, Samples(20.f));
            }
            const float inGain = inGain_.Next() * fade;
            const float x = 0.5f * (inL + inR) * inGain;

            // Pre-delay, crossfading old → new tap on a change.
            float d = pre_.Read(preCur_);
            if (preXfade_ > 0) {
                const float t = static_cast<float>(preXfade_) / static_cast<float>(preXfadeLen_);
                d = d * (1.f - t) + pre_.Read(preOld_) * t;
                --preXfade_;
            }
            pre_.Write(x);

            // Input bandwidth (fixed 18 kHz, ≤ 0.45 fs).
            bw_ += bwK_ * (d - bw_);
            const float id1 = inDiff1_.Next();
            const float id2 = inDiff2_.Next();
            float s = bw_;
            s = inAp_[0].Process(s, id1, lenIn_[0]);
            s = inAp_[1].Process(s, id1, lenIn_[1]);
            s = inAp_[2].Process(s, id2, lenIn_[2]);
            s = inAp_[3].Process(s, id2, lenIn_[3]);

            // Figure-8 tank.
            const float g = decay_.Next();
            const float dk = dampK_.Next();
            const float endL = delB_[0].Read(lenB_[0]);
            const float endR = delB_[1].Read(lenB_[1]);
            const float nextSin = lfoSin_ * rotC + lfoCos_ * rotS;
            lfoCos_ = lfoCos_ * rotC - lfoSin_ * rotS;
            lfoSin_ = nextSin;
            const float modL = static_cast<float>(lenMod_[0]) + excursion_ * lfoSin_;
            const float modR = static_cast<float>(lenMod_[1]) + excursion_ * lfoCos_;
            for (int h = 0; h < 2; ++h) {
                float v = s + g * (h == 0 ? endR : endL);
                v = modAp_[h].ProcessFrac(v, -kDecayDiff1, h == 0 ? modL : modR);
                const float delayed = delA_[h].Read(lenA_[h]);
                delA_[h].Write(v);
                damp_[h] += dk * (delayed - damp_[h]);
                v = damp_[h] * g;
                v = ap2_[h].Process(v, kDecayDiff2, lenAp2_[h]);
                delB_[h].Write(v);
            }

            // Dattorro output taps (Table 2), scaled with size and rate.
            float yL = delA_[1].Read(tap_[0]) + delA_[1].Read(tap_[1]) - ap2_[1].Peek(tap_[2]) +
                       delB_[1].Read(tap_[3]) - delA_[0].Read(tap_[4]) - ap2_[0].Peek(tap_[5]) -
                       delB_[0].Read(tap_[6]);
            float yR = delA_[0].Read(tap_[7]) + delA_[0].Read(tap_[8]) - ap2_[0].Peek(tap_[9]) +
                       delB_[0].Read(tap_[10]) - delA_[1].Read(tap_[11]) - ap2_[1].Peek(tap_[12]) -
                       delB_[1].Read(tap_[13]);
            yL *= kWetNorm * fade;
            yR *= kWetNorm * fade;
            hpf_.processFrame(yL, yR);

            const float wet = wet_.Next();
            const float dry = dry_.Next();
            const float wl = wet * yL;
            const float wr = wet * yR;
            const float a = std::max(wl < 0.f ? -wl : wl, wr < 0.f ? -wr : wr);
            if (a > blockPeak) blockPeak = a;
            frame[0] = inL * dry + wl;
            if (channels > 1) frame[1] = inR * dry + wr;
            for (int c = 2; c < channels; ++c) frame[c] *= dry;
        }
        // Reverb-off: run until the tail is below −90 dBFS for longer than the
        // longest pre-delay plus diffusion, then clear and hard-bypass.
        if (!params_.enabled && inGain_.At(0.f) && dry_.At(1.f) && !fadePending_) {
            if (blockPeak < 3.1623e-5f) {
                quietFrames_ += frames;
                if (quietFrames_ > Samples(260.f)) {
                    ClearState();
                    idle_ = true;
                }
            } else {
                quietFrames_ = 0;
            }
        }
    }

private:
    static constexpr int kInDiff[4] = {142, 107, 379, 277};
    static constexpr int kTapsRef[14] = {266, 2974, 1913, 1996, 1990, 187, 1066,
                                         353, 3627, 1228, 2673, 2111, 335, 121};
    static constexpr float kDecayDiff1 = 0.70f;
    static constexpr float kDecayDiff2 = 0.50f;

    struct Line {
        std::vector<float> buf;
        int mask = 0;
        int w = 0;
        void Alloc(int minLen) {
            int n = 1;
            while (n < minLen + 2) n <<= 1;
            buf.assign(static_cast<size_t>(n), 0.f);
            mask = n - 1;
            w = 0;
        }
        void Clear() { std::fill(buf.begin(), buf.end(), 0.f); w = 0; }
        /** Sample written [n] writes ago (n ≥ 1 before this sample's Write). */
        float Read(int n) const { return buf[static_cast<size_t>((w - n) & mask)]; }
        float ReadFrac(float n) const {
            const int i = static_cast<int>(n);
            const float f = n - static_cast<float>(i);
            const float a = Read(i);
            const float b = Read(i + 1);
            return a + (b - a) * f;
        }
        void Write(float v) {
            buf[static_cast<size_t>(w)] = v;
            w = (w + 1) & mask;
        }
    };
    struct Allpass {
        Line line;
        void Alloc(int n) { line.Alloc(n); }
        void Clear() { line.Clear(); }
        float Process(float x, float g, int len) {
            const float d = line.Read(len);
            const float y = d - g * x;
            line.Write(x + g * y);
            return y;
        }
        float ProcessFrac(float x, float g, float len) {
            const float d = line.ReadFrac(len);
            const float y = d - g * x;
            line.Write(x + g * y);
            return y;
        }
        float Peek(int n) const { return line.Read(n); }
    };

    int Samples(float ms) const {
        const int n = static_cast<int>(ms * 0.001f * static_cast<float>(sampleRate_) + 0.5f);
        return n < 1 ? 1 : n;
    }

    /** NaN-safe: a NaN from JNI or a stored preset lands on [lo] instead of poisoning the tank. */
    static float Clamp(float v, float lo, float hi) { return !(v >= lo) ? lo : (v > hi ? hi : v); }

    static float ResolveDampingHz(const ReverbParams& p) {
        if (p.dampingHz > 0.f) return p.dampingHz;  // NaN falls through to the legacy value
        const float d = Clamp(p.damping, 0.f, 1.f);
        return 20000.f * std::pow(0.05f, d);  // R12-07 legacy migration
    }

    int Scaled(int refLen, float size) const {
        const double n = std::round(static_cast<double>(refLen) * size * sampleRate_ / kRefRate);
        return n < 1.0 ? 1 : static_cast<int>(n);
    }

    void RebuildLengths(float size) {
        appliedSize_ = size;
        for (int i = 0; i < 4; ++i) lenIn_[i] = Scaled(kInDiff[i], size);
        lenMod_[0] = Scaled(672, size);
        lenMod_[1] = Scaled(908, size);
        lenA_[0] = Scaled(4453, size);
        lenA_[1] = Scaled(4217, size);
        lenAp2_[0] = Scaled(1800, size);
        lenAp2_[1] = Scaled(2656, size);
        lenB_[0] = Scaled(3720, size);
        lenB_[1] = Scaled(3163, size);
        const int lineFor[14] = {lenA_[1], lenA_[1], lenAp2_[1], lenB_[1], lenA_[0], lenAp2_[0], lenB_[0],
                                 lenA_[0], lenA_[0], lenAp2_[0], lenB_[0], lenA_[1], lenAp2_[1], lenB_[1]};
        for (int i = 0; i < 14; ++i) tap_[i] = std::min(Scaled(kTapsRef[i], size), lineFor[i] - 1);
        excursion_ = static_cast<float>(0.00054 * sampleRate_);
    }

    /** Actual half-loop time for [size] at this rate, so RT60 holds across rates. */
    double HalfLoopFor(float size) const {
        const int sum = Scaled(672, size) + Scaled(4453, size) + Scaled(1800, size) + Scaled(3720, size) +
                        Scaled(908, size) + Scaled(4217, size) + Scaled(2656, size) + Scaled(3163, size);
        return 0.5 * static_cast<double>(sum) / static_cast<double>(sampleRate_);
    }

    void BeginFade(float ms, bool resize) {
        resizePending_ = resizePending_ || resize;
        fadePending_ = true;
        fade_.SetTarget(0.f, Samples(ms));
        if (fade_.At(0.f)) fade_.cur = 0.f;  // already silent: rebuild on the next sample
    }

    /** Decay gain for RT60 at 1 kHz, compensating the damping loss there. */
    float DecayFor(float rt60, float dampCoeffA, double halfLoopSec) const {
        // A figure-8 tank with allpasses in the loop decays non-exponentially: the
        // modes with the most allpass group delay decay slowest and dominate the
        // late (T30) energy, and short decays are only a few tank passes long. The
        // measured T30 therefore exceeds the ideal loop-gain RT60 by a factor that
        // grows with the dB lost per half loop, x. Fitted on the R21.3-12 IR test
        // (1 kHz octave band, all built-in presets, 44.1–192 kHz):
        //   T30 / RT60_design ≈ 1 + 0.00259·x + 0.000222·x²
        // Solve RT60_design·(1 + err(x(RT60_design))) = RT60 by fixed-point iteration.
        double design = rt60;
        for (int it = 0; it < 8; ++it) {
            const double x = 60.0 * halfLoopSec / design;
            design = rt60 / (1.0 + 0.00259 * x + 0.000222 * x * x);
        }
        const double gHalfSq = std::pow(10.0, -3.0 * halfLoopSec / design);
        // One pole y = (1−a)x + a·y⁻¹: |H(1 kHz)|.
        const double w = 2.0 * 3.14159265358979323846 * 1000.0 / sampleRate_;
        const double a = dampCoeffA;
        const double h = (1.0 - a) / std::sqrt(1.0 - 2.0 * a * std::cos(w) + a * a);
        // Per half: decay applied twice, damping once → g²·h = 10^(−3·T_half/RT60).
        double g = std::sqrt(gHalfSq / h);
        if (g > 0.9999) g = 0.9999;
        return static_cast<float>(g);
    }

    void ApplyParams(const ReverbParams& in, bool snap) {
        const ReverbParams prev = params_;
        ReverbParams p = in;
        p.decaySec = Clamp(p.decaySec, 0.1f, 10.f);
        p.size = Clamp(p.size, kMinSize, kMaxSize);
        p.preDelayMs = Clamp(p.preDelayMs, 0.f, kMaxPreDelayMs);
        p.dampingHz = Clamp(ResolveDampingHz(p), 1000.f, 20000.f);
        p.diffusion = Clamp(p.diffusion, 0.f, 1.f);
        p.wet = Clamp(p.wet, 0.f, 1.f);
        p.dry = Clamp(p.dry, 0.f, 1.f);
        p.wetLowCutHz = Clamp(p.wetLowCutHz, 20.f, 1000.f);
        params_ = p;
        const int n = snap ? 0 : Samples(20.f);
        const float fs = static_cast<float>(sampleRate_);
        const float twoPi = 6.28318530717958647692f;

        // Lengths: immediate on snap or from idle, otherwise a faded rebuild.
        if (snap || idle_) {
            RebuildLengths(p.size);
            resizePending_ = false;
        } else if (p.size != appliedSize_) {
            BeginFade(20.f, /*resize=*/true);
        }

        const float bwHz = std::min(18000.f, 0.45f * fs);
        bwK_ = 1.f - std::exp(-twoPi * bwHz / fs);
        const float dampHz = std::min(p.dampingHz, 0.45f * fs);
        const float dampA = std::exp(-twoPi * dampHz / fs);
        const float dampK = 1.f - dampA;
        // For the target size: a faded resize rebuilds the lengths later, but the
        // decay ramp starts now and must land on the new loop time.
        const float g = DecayFor(p.decaySec, dampA, HalfLoopFor(p.size));
        const float d1 = 0.75f * p.diffusion;
        const float d2 = 0.625f * p.diffusion;

        // Pre-delay: crossfade the old and new taps over 20 ms (R8.3-04).
        const int pre = std::min(static_cast<int>(p.preDelayMs * 0.001f * fs + 0.5f), pre_.mask - 2);
        const int preTap = pre < 1 ? 1 : pre;
        if (snap || idle_) {
            preCur_ = preTap;
            preXfade_ = 0;
        } else if (preTap != preCur_) {
            preOld_ = preCur_;
            preCur_ = preTap;
            preXfadeLen_ = Samples(20.f);
            preXfade_ = preXfadeLen_;
        }

        EqBandParams hp{EqBandType::HighPass, p.wetLowCutHz, 0.f, 0.70710678f, true};
        const bool wasIdle = idle_;
        if (p.enabled && wasIdle) {
            // Reverb-on starts from cleared state and ramps the input and dry in.
            ClearState();
            idle_ = false;
            fade_.Snap(1.f);
            fadePending_ = false;
            inGain_.Snap(0.f);
            dry_.Snap(1.f);
            wet_.Snap(p.wet);
            decay_.Snap(g);
            dampK_.Snap(dampK);
            inDiff1_.Snap(d1);
            inDiff2_.Snap(d2);
            hpf_.snapTo(hp, sampleRate_);
            inGain_.SetTarget(1.f, snap ? 0 : Samples(20.f));
            dry_.SetTarget(p.dry, snap ? 0 : Samples(20.f));
            return;
        }
        if (snap) {
            decay_.Snap(g);
            dampK_.Snap(dampK);
            inDiff1_.Snap(d1);
            inDiff2_.Snap(d2);
            wet_.Snap(p.wet);
            dry_.Snap(p.enabled ? p.dry : 1.f);
            inGain_.Snap(p.enabled ? 1.f : 0.f);
            hpf_.snapTo(hp, sampleRate_);
            if (!p.enabled) idle_ = true;
            return;
        }
        decay_.SetTarget(g, n);
        dampK_.SetTarget(dampK, n);
        inDiff1_.SetTarget(d1, n);
        inDiff2_.SetTarget(d2, n);
        // Reverb-off keeps the last wet level so the tail decays naturally.
        if (p.enabled) wet_.SetTarget(p.wet, n);
        dry_.SetTarget(p.enabled ? p.dry : 1.f, n);
        inGain_.SetTarget(p.enabled ? 1.f : 0.f, n);
        if (p.wetLowCutHz != prev.wetLowCutHz || idle_) hpf_.setTarget(hp, sampleRate_, n);
        quietFrames_ = 0;
    }

    ReverbParams params_{};
    int sampleRate_ = 48000;
    bool idle_ = true;

    Line pre_;
    Allpass inAp_[4];
    Allpass modAp_[2];
    Line delA_[2];
    Allpass ap2_[2];
    Line delB_[2];
    float damp_[2] = {0.f, 0.f};
    float bw_ = 0.f;
    float bwK_ = 1.f;

    int lenIn_[4] = {1, 1, 1, 1};
    int lenMod_[2] = {1, 1}, lenA_[2] = {1, 1}, lenAp2_[2] = {1, 1}, lenB_[2] = {1, 1};
    int tap_[14] = {};
    float excursion_ = 0.f;
    float lfoSin_ = 0.f, lfoCos_ = 1.f;
    float appliedSize_ = 1.f;

    int preCur_ = 1, preOld_ = 1, preXfade_ = 0, preXfadeLen_ = 1;

    LinearRamp wet_, dry_, inGain_, fade_, decay_, dampK_, inDiff1_, inDiff2_;
    bool fadePending_ = false;
    bool resizePending_ = false;
    int quietFrames_ = 0;
    RampedStereoBiquad hpf_;
};

}  // namespace trackforge
