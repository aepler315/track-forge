#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <vector>

namespace trackforge {

/**
 * DSD → PCM conditioning in the decode worker (§8.2 R8.2-03).
 *
 * FFmpeg's dsd_* decoders already output float PCM at DSD/8 (352.8 kHz for
 * DSD64, 705.6 kHz for DSD128, …) with the DSD ultrasonic noise still in it.
 * This stage low-passes that output (passband ≤ 24 kHz when the engine runs at
 * ≤ 96 kHz, 50 kHz above), decimates it by an integer factor to the PCM target
 * rate (176.4 kHz) and applies the fixed −6 dB DSD level, before the ring.
 *
 * Linear-phase windowed-sinc FIR, polyphase (only kept outputs are computed).
 * Group delay is compensated: after Reset() the first output sample lines up with
 * the first input sample, and Flush() drains the tail, so seeks and gapless
 * boundaries stay sample-accurate at the output rate. Stereo interleaved.
 * Configure allocates; Process/Flush only grow the caller's output vector.
 */
inline constexpr double kPiD = 3.14159265358979323846;

class DsdConditioner {
public:
    static constexpr float kGainDb = -6.f;
    static constexpr int kTargetRate = 176400;

    /** Passband edge for an engine rate (R8.2-03). */
    static double PassbandForEngineRate(int engine_rate) {
        return engine_rate > 0 && engine_rate <= 96000 ? 24000.0 : 50000.0;
    }

    /** Output rate for a decoder rate: 176.4 kHz when it divides evenly, else the input rate. */
    static int OutputRateFor(int input_rate) {
        if (input_rate > kTargetRate && input_rate % kTargetRate == 0) return kTargetRate;
        return input_rate;
    }

    bool Configure(int input_rate, double passband_hz) {
        if (input_rate <= 0) return false;
        in_rate_ = input_rate;
        out_rate_ = OutputRateFor(input_rate);
        factor_ = in_rate_ / out_rate_;
        passband_ = passband_hz;
        // Transition band from the passband edge to just below the output Nyquist
        // (or 2× passband, whichever is lower): ~100 dB stopband with a Kaiser window.
        const double nyquist_out = 0.5 * out_rate_;
        double stop = std::min(nyquist_out, passband_hz * 1.6);
        if (stop <= passband_hz) stop = passband_hz * 1.25;
        const double transition = (stop - passband_hz) / in_rate_;  // normalized
        const double atten = 100.0;
        const double beta = 0.1102 * (atten - 8.7);
        int taps = static_cast<int>(std::ceil((atten - 8.0) / (2.285 * 2.0 * kPiD * transition))) + 1;
        if (taps % 2 == 0) ++taps;
        taps = std::max(taps, 31);
        taps_.assign(static_cast<size_t>(taps), 0.f);
        const double fc = (passband_hz + stop) * 0.5 / in_rate_;  // cutoff, cycles/sample
        const double gain = std::pow(10.0, kGainDb / 20.0);
        const int mid = taps / 2;
        double sum = 0.0;
        std::vector<double> h(static_cast<size_t>(taps));
        for (int i = 0; i < taps; ++i) {
            const double n = static_cast<double>(i - mid);
            const double sinc = n == 0.0 ? 2.0 * fc : std::sin(2.0 * kPiD * fc * n) / (kPiD * n);
            const double r = 2.0 * i / (taps - 1) - 1.0;
            const double w = BesselI0(beta * std::sqrt(std::max(0.0, 1.0 - r * r))) / BesselI0(beta);
            h[static_cast<size_t>(i)] = sinc * w;
            sum += h[static_cast<size_t>(i)];
        }
        for (int i = 0; i < taps; ++i) taps_[static_cast<size_t>(i)] = static_cast<float>(h[static_cast<size_t>(i)] / sum * gain);
        history_.assign(static_cast<size_t>(taps) * 2u * 2u, 0.f);
        Reset();
        return true;
    }

    /** Clear history (seek / discontinuity); the next input sample is output time zero. */
    void Reset() {
        std::fill(history_.begin(), history_.end(), 0.f);
        pos_ = 0;
        phase_ = 0;
        // Group delay in input samples is (taps − 1) / 2; drop that many inputs'
        // worth of output so output k aligns with input k·factor.
        pending_delay_ = static_cast<long>(taps_.size() / 2);
    }

    int InputRate() const { return in_rate_; }
    int OutputRate() const { return out_rate_; }
    int Factor() const { return factor_; }
    double Passband() const { return passband_; }
    size_t Taps() const { return taps_.size(); }

    /** Filter [frames] interleaved stereo input frames; appends output frames to [out]. */
    void Process(const float* in, size_t frames, std::vector<float>& out) {
        for (size_t i = 0; i < frames; ++i) Push(in[i * 2], in[i * 2 + 1], out);
    }

    /** Drain the group-delay tail at end of stream (zeros in). */
    void Flush(std::vector<float>& out) {
        const size_t tail = taps_.size() / 2;
        for (size_t i = 0; i < tail; ++i) Push(0.f, 0.f, out);
    }

private:
    static double BesselI0(double x) {
        double sum = 1.0, term = 1.0;
        const double q = x * x * 0.25;
        for (int k = 1; k < 64; ++k) {
            term *= q / (static_cast<double>(k) * k);
            sum += term;
            if (term < 1e-12 * sum) break;
        }
        return sum;
    }

    void Push(float l, float r, std::vector<float>& out) {
        const size_t n = taps_.size();
        // Doubled circular history so a contiguous window is always available.
        history_[pos_ * 2] = l;
        history_[pos_ * 2 + 1] = r;
        history_[(pos_ + n) * 2] = l;
        history_[(pos_ + n) * 2 + 1] = r;
        pos_ = (pos_ + 1) % n;
        if (pending_delay_ > 0) {
            --pending_delay_;
            return;
        }
        if (phase_++ % factor_ != 0) return;
        // Window = the last n inputs, oldest first, starting at pos_.
        const float* w = &history_[pos_ * 2];
        float accL = 0.f, accR = 0.f;
        for (size_t k = 0; k < n; ++k) {
            const float c = taps_[k];
            accL += c * w[k * 2];
            accR += c * w[k * 2 + 1];
        }
        out.push_back(accL);
        out.push_back(accR);
    }

    int in_rate_ = 0;
    int out_rate_ = 0;
    int factor_ = 1;
    double passband_ = 50000.0;
    std::vector<float> taps_;
    std::vector<float> history_;
    size_t pos_ = 0;
    long phase_ = 0;
    long pending_delay_ = 0;
};

}  // namespace trackforge
