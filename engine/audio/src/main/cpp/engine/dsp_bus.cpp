#include "dsp_bus.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace trackforge {
namespace {

constexpr float kRampMs = 20.f;  // §8.3 coefficient smoothing 10–30 ms
constexpr float kLimiterReleaseMs = 60.f;  // §8.8 release 50–100 ms
constexpr int kMaxLimFrames =
    static_cast<int>(DspBus::kMaxSampleRate * DspBus::kMaxLookaheadMs / 1000.f);

inline float FastAbs(float x) { return x < 0.f ? -x : x; }

inline float Clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

bool SameReverb(const ReverbParams& a, const ReverbParams& b) {
    return a.enabled == b.enabled && a.decaySec == b.decaySec && a.size == b.size &&
           a.preDelayMs == b.preDelayMs && a.damping == b.damping && a.dampingHz == b.dampingHz &&
           a.diffusion == b.diffusion && a.wet == b.wet && a.dry == b.dry &&
           a.wetLowCutHz == b.wetLowCutHz;
}

bool SameStretch(const StretchParams& a, const StretchParams& b) {
    return a.tempoRatio == b.tempoRatio && a.pitchSemitones == b.pitchSemitones &&
           a.pitchCents == b.pitchCents && a.formantPreserve == b.formantPreserve;
}

/**
 * R12-15 EQ swap crossfade law, t in [0, 1): equal-power (cos/sin), as the task
 * specifies. The two chains carry the same programme (coherent), for which §8.4
 * uses equal-gain; the owner ratifies the law in BN-145. Change it only here.
 */
inline void EqSwapGains(float t, float* gOut, float* gIn) {
    const float a = t * 1.5707963267948966f;
    *gOut = std::cos(a);
    *gIn = std::sin(a);
}

/** Click bus soft clipper (R8.1-11): transparent below 0.7, smooth knee to 1.0. */
inline float SoftClipClick(float s) {
    const float a = FastAbs(s);
    if (a <= 0.7f) return s;
    const float shaped = 0.7f + 0.3f * std::tanh((a - 0.7f) / 0.3f);
    return s < 0.f ? -shaped : shaped;
}

}  // namespace

// --- SongFrontEnd -------------------------------------------------------------

SongFrontEnd::SongFrontEnd() {
    work_.resize(4096);
    preGain_.Snap(1.f);
    isoL_.Snap(1.f);
    isoR_.Snap(1.f);
    stretch_.Configure(params_.stretch, sampleRate_, 2);
}

void SongFrontEnd::SetSampleRate(int sampleRate) {
    if (sampleRate <= 0) return;
    sampleRate_ = sampleRate;
    stretch_.SetSampleRate(sampleRate);
}

float SongFrontEnd::ResolveGain(const DspParams& p) {
    // R8.8-03 clip protection: clamps only the RG + preamp component. Known peak ->
    // min(gain + preamp, -20*log10(peak)). Unknown peak -> the limiter guards; with
    // the limiter off, positive RG gain is capped at 0 dB. Trim stays outside.
    float rgLin = std::pow(10.f, (p.rgGainDb + p.rgPreampDb) / 20.f);
    if (p.clipProtection) {
        if (p.rgPeak > 0.f) {
            rgLin = std::min(rgLin, 1.f / p.rgPeak);
        } else if (!p.limiterOn) {
            rgLin = std::min(rgLin, 1.f);
        }
    }
    return std::pow(10.f, p.trimDb / 20.f) * rgLin;
}

void SongFrontEnd::Apply(const DspParams& p, int rampSamples) {
    const DspParams previous = params_;
    params_ = p;
    const float g = ResolveGain(p);
    if (rampSamples <= 0) preGain_.Snap(g); else preGain_.SetTarget(g, rampSamples);
    // Leave the stretcher untouched when tempo/pitch did not change (§8.3).
    if (!SameStretch(previous.stretch, p.stretch)) stretch_.Configure(p.stretch, sampleRate_, 2);
}

void SongFrontEnd::ScheduleStep(const DspParams& p, int frame) {
    const DspParams previous = params_;
    params_ = p;
    if (!SameStretch(previous.stretch, p.stretch)) stretch_.Configure(p.stretch, sampleRate_, 2);
    const float g = ResolveGain(p);
    if (frame <= 0) {
        preGain_.Snap(g);
        stepPending_ = false;
    } else {
        stepPending_ = true;
        stepFrame_ = frame;
        stepGain_ = g;
    }
}

void SongFrontEnd::SetIso(int iso, int rampSamples) {
    // §11: 1 = left only (mute R), 2 = right only (mute L).
    const float l = iso == 2 ? 0.f : 1.f;
    const float r = iso == 1 ? 0.f : 1.f;
    if (rampSamples <= 0) {
        isoL_.Snap(l);
        isoR_.Snap(r);
    } else {
        isoL_.SetTarget(l, rampSamples);
        isoR_.SetTarget(r, rampSamples);
    }
}

void SongFrontEnd::Reset() {
    if (realtimeThread) callbackFrontResets.fetch_add(1, std::memory_order_relaxed);
    stretch_.Reset();
}

void SongFrontEnd::Clear() {
    NonRealtimeWork();  // counted as forbidden work if it ever runs on the callback
    stretch_.Reset();
    preGain_.Snap(1.f);
    isoL_.Snap(1.f);
    isoR_.Snap(1.f);
    stepPending_ = false;
}

bool SongFrontEnd::TargetUnity() const {
    const float g = stepPending_ ? stepGain_ : preGain_.target;
    return g == 1.f && isoL_.target == 1.f && isoR_.target == 1.f && !stretch_.IsActive();
}

bool SongFrontEnd::Settled() const {
    return preGain_.Settled() && isoL_.Settled() && isoR_.Settled() && !stepPending_;
}

void SongFrontEnd::Process(const float* in, int inFrames, float* out, int outFrames, int channels) {
    const int srcFrames = inFrames > 0 ? inFrames : outFrames;
    const size_t srcSamples = static_cast<size_t>(srcFrames) * static_cast<size_t>(channels);
    if (work_.size() < srcSamples) {
        std::memset(out, 0, static_cast<size_t>(outFrames) * channels * sizeof(float));
        return;
    }
    if (in != nullptr && srcFrames > 0) {
        std::memcpy(work_.data(), in, srcSamples * sizeof(float));
    } else {
        std::memset(work_.data(), 0, srcSamples * sizeof(float));
    }

    // trim -> channel isolation -> RG/preamp (one smoothed gain each).
    const bool gainIdle = preGain_.At(1.f) && !stepPending_;
    const bool isoIdle = isoL_.At(1.f) && isoR_.At(1.f);
    if (!gainIdle || !isoIdle) {
        float* w = work_.data();
        for (int i = 0; i < srcFrames; ++i) {
            if (stepPending_ && i == stepFrame_) {
                preGain_.Snap(stepGain_);  // R8.3-02: per-track step at the boundary sample
                stepPending_ = false;
            }
            const float g = preGain_.Next();
            float* frame = w + static_cast<size_t>(i) * static_cast<size_t>(channels);
            if (channels == 1) {
                frame[0] *= g;
                isoL_.Next();  // isolation is a stereo stage; keep its ramp moving
                isoR_.Next();
                continue;
            }
            frame[0] *= g * isoL_.Next();
            frame[1] *= g * isoR_.Next();
            for (int c = 2; c < channels; ++c) frame[c] *= g;
        }
        if (stepPending_) {  // boundary at or past this buffer's end
            preGain_.Snap(stepGain_);
            stepPending_ = false;
        }
    }

    if (stretch_.IsActive()) {
        stretch_.Process(work_.data(), srcFrames, out, outFrames, channels);
    } else {
        const int n = std::min(srcFrames, outFrames);
        std::memcpy(out, work_.data(), static_cast<size_t>(n) * static_cast<size_t>(channels) * sizeof(float));
        if (outFrames > n) {
            std::memset(out + n * channels, 0, static_cast<size_t>(outFrames - n) * channels * sizeof(float));
        }
    }
}

// --- DspBus ------------------------------------------------------------------

float DspBus::DbToLin(float db) {
    return std::pow(10.f, db / 20.f);
}

DspBus::DspBus() {
    limDelay_.assign(static_cast<size_t>(kMaxLimFrames) * 2u, 0.f);
    limGainRing_.assign(static_cast<size_t>(kMaxLimFrames), 1.f);
    limDqIdx_.assign(static_cast<size_t>(kMaxLimFrames) + 2u, 0);
    limDqVal_.assign(static_cast<size_t>(kMaxLimFrames) + 2u, 0.f);
    eqPre_[0].Snap(1.f);
    eqPre_[1].Snap(1.f);
    // Defaults: limiter on (§8.8) — not a null-test unity chain until Configure turns it off.
    ApplyConfig(DspParams{}, /*snap=*/true);
}

DspBus& DspBus::Instance() {
    static DspBus bus;
    return bus;
}

void DspBus::Configure(const DspParams& params) { pending_.Publish(params); }

void DspBus::ApplyPending() {
    const unsigned cancelGen = cancelGen_.load(std::memory_order_acquire);
    if (cancelGen != seenCancelGen_) {
        seenCancelGen_ = cancelGen;
        nextConfigured_ = false;
        nextApplyPending_ = false;
        if (nextLive_) {
            // Dropped mid-crossfade (R8.1-01): B's front is released dirty and the
            // pre-cleared spare takes its place; the clear runs off the callback.
            ReleaseFront(next_);
            const int released = next_;
            next_ = spare_;
            spare_ = released;
            nextLive_ = false;
        }
    }
    AdoptPendingNext();
    NextMsg upcoming;
    if (pendingNext_.Consume(upcoming) && upcoming.gen == cancelGen) ApplyNext(upcoming.params);
    DspParams next;
    if (pending_.Consume(next)) {
        // Actual stream rate and fixed lookahead capacity are owned off callback.
        next.sampleRate = params_.sampleRate;
        next.limiterLookaheadMs = params_.limiterLookaheadMs;
        ApplyConfig(next, /*snap=*/false);
    }
    if (stop_.exchange(false, std::memory_order_acq_rel)) {
        // §8.10 Stop: everything cleared, EQ included, and every smoother lands
        // on its target so the next start does not ramp from the old song.
        {
            const DspParams current = params_;
            ApplyConfig(current, /*snap=*/true);
        }
        fronts_[active_].Reset();
        if (FrontClean(next_)) fronts_[next_].Reset();
        ClearLimiter();
        reverb_.Stop();
        for (auto& chain : eq_) for (auto& band : chain) band.reset();
    }
    // R12-15: a swap that arrived during a fade starts once that fade has ended.
    if (eqSwapPending_ && eqFadeLen_ == 0) {
        eqSwapPending_ = false;
        StartEqSwap();
        PublishUnity();
    }
    // After the snapshot, so a jump that lands with reverb-off flushes the tail too.
    if (discontinuity_.exchange(false, std::memory_order_acq_rel)) {
        // §8.10 user jump / hard skip: stretch reset, limiter cleared, reverb
        // flushed with a 30 ms fade; EQ state is kept.
        fronts_[active_].Reset();
        if (FrontClean(next_)) fronts_[next_].Reset();
        ClearLimiter();
        reverb_.Flush();
    }
    if (const uint32_t seed = pendingDitherSeed_.exchange(0u, std::memory_order_acq_rel)) dither_.Seed(seed);
    // A stream reopen can change the delivered format without a new DSP snapshot;
    // dither (and so unity) depends on it.
    const int bits = deliveredBits_.load(std::memory_order_acquire);
    if (bits != appliedBits_) {
        appliedBits_ = bits;
        targetUnity_ = CalculateUnity();
        publishedUnity_.store(targetUnity_, std::memory_order_release);
    }
    Overlay nextOverlay{};
    if (overlay_.Consume(nextOverlay)) ApplyOverlay(nextOverlay.iso, nextOverlay.on, nextOverlay.bpm, nextOverlay.num, nextOverlay.den, nextOverlay.offset, nextOverlay.gain, nextOverlay.beats);
}

int DspBus::RampSamples() const {
    const int sr = params_.sampleRate > 0 ? params_.sampleRate : 48000;
    const int n = static_cast<int>(kRampMs * 0.001f * static_cast<float>(sr));
    return n < 1 ? 1 : n;
}

void DspBus::SetIsoTargets(int iso, int samples) {
    // A dirty front belongs to the clearing thread; it takes the iso on adoption.
    fronts_[active_].SetIso(iso, samples);
    if (FrontClean(next_)) fronts_[next_].SetIso(iso, samples);
}

bool DspBus::HasDirtyFront() const {
    for (int i = 0; i < kFronts; ++i) if (!FrontClean(i)) return true;
    return false;
}

int DspBus::ServiceSpareFronts() {
    int cleared = 0;
    for (int i = 0; i < kFronts; ++i) {
        if (FrontClean(i)) continue;
        fronts_[i].Clear();
        frontDirty_[i].store(false, std::memory_order_release);
        ++cleared;
    }
    return cleared;
}

void DspBus::PrepareNextFront() {
    // Every dirty front, not only front B: a cancel still in the mailbox rotates
    // the spare into front B at the next buffer, so the spare must be clean too.
    ServiceSpareFronts();
}

void DspBus::AdoptPendingNext() {
    // A ConfigureNext that met a dirty front B lands once the front is clean.
    if (nextApplyPending_ && FrontClean(next_)) {
        nextApplyPending_ = false;
        ApplyNext(nextParams_);
    }
}

void DspBus::ApplyNext(const DspParams& p) {
    nextParams_ = p;
    nextConfigured_ = true;
    if (!FrontClean(next_)) {
        nextApplyPending_ = true;
        return;
    }
    SongFrontEnd& f = fronts_[next_];
    // A front already sounding in a crossfade ramps; a spare one steps.
    f.Apply(p, nextLive_ ? RampSamples() : 0);
    if (!nextLive_) f.SetIso(params_.channelIso, 0);
}

void DspBus::PublishUnity() {
    targetUnity_ = CalculateUnity();
    publishedUnity_.store(targetUnity_, std::memory_order_release);
}

int DspBus::SourceFramesForNext(int outFrames) {
    if (!FrontClean(next_)) return outFrames;  // not reached: PrepareNextFront runs first
    SongFrontEnd& f = fronts_[next_];
    if (!nextConfigured_) {
        // No ConfigureNext from the host: the incoming song inherits the current
        // front-end parameters (pre-dual-bus behaviour).
        nextParams_ = fronts_[active_].Params();
        nextConfigured_ = true;
        f.Apply(nextParams_, 0);
        f.SetIso(params_.channelIso, 0);
    }
    return f.SourceFramesFor(outFrames);
}

void DspBus::ProcessFront(int slot, const float* in, int inFrames, float* out, int outFrames, int channels) {
    if (outFrames <= 0 || channels <= 0) return;
    if (slot != 0) {
        if (!FrontClean(next_)) {
            // Never touch a front the clearing thread owns: B renders silent.
            spareMisses_.fetch_add(1, std::memory_order_relaxed);
            std::memset(out, 0, static_cast<size_t>(outFrames) * static_cast<size_t>(channels) * sizeof(float));
            return;
        }
        nextLive_ = true;
    }
    fronts_[slot == 0 ? active_ : next_].Process(in, inFrames, out, outFrames, channels);
}

void DspBus::PromoteNext(bool crossfade, int splitFrame) {
    // A hard skip promotes from a control thread (gate held) and may follow a
    // ConfigureNext that no callback has consumed yet (paused, or opened on demand):
    // drain the mailboxes first (a stale current-song snapshot must not land after
    // the step), exactly as the next buffer boundary would.
    ApplyPending();
    if (crossfade && !FrontClean(next_)) {
        // Front B is still owned by the clearing thread (it never sounded): the
        // current front must never become one, so degrade to a step and count it.
        spareMisses_.fetch_add(1, std::memory_order_relaxed);
        if (nextConfigured_) fronts_[active_].ScheduleStep(nextParams_, splitFrame);
    } else if (crossfade) {
        // Front B carries on as the current song (R8.1-01). The outgoing front is
        // released dirty and cleared off the callback; the pre-cleared spare
        // becomes front B. Only indices change here: no memset, no allocation.
        const int released = active_;
        active_ = next_;
        next_ = spare_;
        spare_ = released;
        ReleaseFront(released);
    } else if (nextConfigured_) {
        fronts_[active_].ScheduleStep(nextParams_, splitFrame);
    }
    nextConfigured_ = false;
    nextApplyPending_ = false;
    nextLive_ = false;
    PublishUnity();
}

void DspBus::ApplyConfig(const DspParams& incoming, bool snap) {
    const DspParams previous = params_;
    // Practice overlay is owned by SetPracticeOverlay — don't let a DSP snapshot wipe it.
    params_ = incoming;
    params_.channelIso = previous.channelIso;
    params_.metroOn = previous.metroOn;
    params_.metroBpm = previous.metroBpm;
    params_.metroNum = previous.metroNum;
    params_.metroDen = previous.metroDen;
    params_.metroOffsetMs = previous.metroOffsetMs;
    params_.metroGain = previous.metroGain;
    params_.countInBeats = previous.countInBeats;
    if (params_.sampleRate <= 0) params_.sampleRate = 48000;
    if (params_.eqBandCount < 0) params_.eqBandCount = 0;
    if (params_.eqBandCount > DspParams::kMaxEqBands) {
        params_.eqBandCount = DspParams::kMaxEqBands;
    }
    const int n = snap ? 0 : RampSamples();

    // Current song's front end: trim, clip-protected RG/preamp, tempo/pitch.
    fronts_[active_].Apply(params_, n);

    // R8.1-09: output gain is never above unity.
    const float out = Clamp(params_.masterVolume, 0.f, 1.f);
    if (snap) outGain_.Snap(out); else outGain_.SetTarget(out, n);

    // R12-15: a structural change crossfades chains; anything else ramps coefficients.
    const bool eqSwap = !snap && params_.eqSwapGen != previous.eqSwapGen;
    if (snap) eqPre_[eqCur_].Snap(EqPreTarget());
    else if (!eqSwap && !eqSwapPending_) eqPre_[eqCur_].SetTarget(EqPreTarget(), n);

    // R8.1-05 balance law: linear attenuation of the opposite channel, unity at centre.
    const float bal = Clamp(params_.balance, -1.f, 1.f);
    const float gl = bal > 0.f ? 1.f - bal : 1.f;
    const float gr = bal < 0.f ? 1.f + bal : 1.f;
    const float w = Clamp(params_.width, 0.f, 2.f);
    const float mono = params_.mono ? 1.f : 0.f;
    const float ceil = Clamp(DbToLin(params_.limiterCeilingDb), DbToLin(-6.f), 1.f);
    if (snap) {
        balL_.Snap(gl);
        balR_.Snap(gr);
        width_.Snap(w);
        mono_.Snap(mono);
        ceiling_.Snap(ceil);
        SetIsoTargets(params_.channelIso, 0);
    } else {
        balL_.SetTarget(gl, n);
        balR_.SetTarget(gr, n);
        width_.SetTarget(w, n);
        mono_.SetTarget(mono, n);
        ceiling_.SetTarget(ceil, n);
    }

    if (snap) {
        RetargetEq(true);
    } else if (eqSwap || eqSwapPending_) {
        // A swap mid-fade (or an edit while one waits) is held: the next fade picks
        // up the latest snapshot when the current one ends.
        if (eqFadeLen_ > 0 || eqSwapPending_) eqSwapPending_ = true;
        else StartEqSwap();
    } else {
        RetargetEq(false);
    }
    // Leave the reverb untouched when its parameters did not change (§8.3).
    if (snap || !SameReverb(previous.reverb, params_.reverb)) {
        reverb_.Configure(params_.reverb, params_.sampleRate);
    }
    RebuildLimiterDelay();

    PublishUnity();
}

float DspBus::EqPreTarget() const {
    return params_.eqEnabled ? DbToLin(params_.eqPreampDb) : 1.f;
}

void DspBus::RetargetEq(bool snap) {
    const double sr = static_cast<double>(params_.sampleRate);
    const int n = snap ? 0 : RampSamples();
    if (snap && (eqFadeLen_ > 0 || eqSwapPending_)) {
        eqSwapPending_ = false;
        RetireOldEq();  // a snap (Stop, rate change) lands without a fade
    }
    RampedStereoBiquad* chain = eq_[eqCur_];
    for (int i = 0; i < DspParams::kMaxEqBands; ++i) {
        EqBandParams band{};
        if (params_.eqEnabled && i < params_.eqBandCount) band = params_.eqBands[i];
        if (snap) chain[i].snapTo(band, sr);
        else chain[i].setTarget(band, sr, n);
    }
}

/**
 * R12-15: start a 20 ms crossfade from the live chain to the other preallocated
 * chain at the new snapshot. The incoming chain starts from cleared state (the
 * fade-in masks its start-up); the outgoing one keeps running its old state.
 * Callback (buffer boundary); no allocation.
 */
void DspBus::StartEqSwap() {
    const double sr = static_cast<double>(params_.sampleRate);
    const int to = 1 - eqCur_;
    bool same = eqPre_[eqCur_].target == EqPreTarget();
    for (int i = 0; i < DspParams::kMaxEqBands; ++i) {
        EqBandParams band{};
        if (params_.eqEnabled && i < params_.eqBandCount) band = params_.eqBands[i];
        eq_[to][i].snapTo(band, sr);
        same = same && eq_[to][i].target() == eq_[eqCur_][i].target();
    }
    if (same) {
        // Nothing audible changes (e.g. A/B with equal slots): no fade, which
        // would only add the crossfade law's mid-point bump to identical signals.
        for (auto& band : eq_[to]) band.snapTo(EqBandParams{}, sr);
        RetargetEq(false);
        return;
    }
    eqPre_[to].Snap(EqPreTarget());
    eqCur_ = to;
    eqFadePos_ = 0;
    eqFadeLen_ = RampSamples();
}

/** The outgoing chain goes idle (identity, cleared) once its fade is over. */
void DspBus::RetireOldEq() {
    const double sr = static_cast<double>(params_.sampleRate);
    const int old = 1 - eqCur_;
    for (auto& band : eq_[old]) band.snapTo(EqBandParams{}, sr);
    eqPre_[old].Snap(1.f);
    eqFadeLen_ = 0;
    eqFadePos_ = 0;
}

void DspBus::SetSampleRate(int sampleRate) {
    if (sampleRate <= 0) return;
    if (params_.sampleRate == sampleRate) return;
    params_.sampleRate = sampleRate;
    RetargetEq(/*snap=*/true);
    // All three, spare included, so adopting a spare never re-plans the stretcher
    // (an allocation) on the callback. Serialized with ServiceSpareFronts.
    for (auto& f : fronts_) f.SetSampleRate(sampleRate);
    reverb_.SetSampleRate(sampleRate);
    RebuildLimiterDelay();
}

int DspBus::SourceFramesFor(int outFrames) {
    ApplyPending();
    return fronts_[active_].SourceFramesFor(outFrames);
}

void DspBus::SetPracticeOverlay(int channelIso, bool metroOn, float bpm, int num, int den,
                                int64_t offsetMs, float gain, int countInBeats) {
    overlay_.Publish({channelIso, metroOn, bpm, num, den, offsetMs, gain, countInBeats});
    // Published at once (not at the next buffer) so a paused engine can pick the
    // right performance mode before it restarts.
    publishedClick_.store(metroOn || countInBeats > 0, std::memory_order_release);
}

void DspBus::ApplyOverlay(int channelIso, bool metroOn, float bpm, int num, int den, int64_t offsetMs, float gain, int countInBeats) {
    params_.channelIso = channelIso < 0 ? 0 : (channelIso > 2 ? 2 : channelIso);
    SetIsoTargets(params_.channelIso, RampSamples());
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
    targetUnity_ = CalculateUnity();
    publishedUnity_.store(targetUnity_, std::memory_order_release);
    publishedCountIn_.store(count_in_beats_left_ > 0, std::memory_order_release);
    publishedClick_.store(params_.metroOn || count_in_beats_left_ > 0, std::memory_order_release);
}

void DspBus::SetSourceTimeMs(int64_t sourceMs) {
    source_time_ms_ = sourceMs < 0 ? 0 : sourceMs;
}

bool DspBus::CountInActive() const {
    return publishedCountIn_.load(std::memory_order_acquire);
}

bool DspBus::IsUnity() const { return publishedUnity_.load(std::memory_order_acquire); }

bool DspBus::CalculateUnity() const {
    if (!fronts_[active_].TargetUnity()) return false;
    if (outGain_.target != 1.f) return false;
    if (eqPre_[eqCur_].target != 1.f) return false;
    if (eqFadeLen_ > 0 || eqSwapPending_) return false;  // R12-15 swap running
    if (params_.eqEnabled) {
        for (int i = 0; i < params_.eqBandCount; ++i) {
            BiquadCoeffs c;
            if (!BiquadCoeffs::Design(params_.eqBands[i], static_cast<double>(params_.sampleRate), &c)) {
                return false;
            }
        }
    }
    if (params_.reverb.enabled) return false;  // an enabled plate is never identity
    if (mono_.target != 0.f) return false;
    if (balL_.target != 1.f || balR_.target != 1.f) return false;
    if (width_.target != 1.f) return false;
    if (params_.metroOn || count_in_beats_left_ > 0) return false;
    // Limiter and dither: treat as non-unity when enabled so null tests can disable them.
    if (params_.limiterOn) return false;
    // Dither runs only for 16/24-bit integer delivery (R8.6-07); float and int32 stay unity.
    {
        const int bits = deliveredBits_.load(std::memory_order_relaxed);
        if (params_.ditherOn && (bits == 16 || bits == 24)) return false;
    }
    return true;
}

bool DspBus::RampsSettled() const {
    if (!fronts_[active_].Settled() || !outGain_.Settled()) return false;
    if (!eqPre_[eqCur_].Settled() || !width_.Settled() || !balL_.Settled() || !balR_.Settled()) return false;
    if (eqFadeLen_ > 0 || eqSwapPending_) return false;
    if (!mono_.Settled() || !ceiling_.Settled()) return false;
    if (!reverb_.Idle()) return false;  // a disabled reverb's tail is still running
    for (const auto& band : eq_[eqCur_]) {
        if (!band.idle()) return false;  // an active band (ramping or not) is never unity
    }
    return true;
}

void DspBus::RebuildLimiterDelay() {
    const int sr = params_.sampleRate > 0 ? params_.sampleRate : 48000;
    float ms = params_.limiterLookaheadMs;
    if (ms > kMaxLookaheadMs) ms = kMaxLookaheadMs;
    int frames = static_cast<int>(ms * 0.001f * static_cast<float>(sr) + 0.5f);
    if (frames < 1) frames = 1;
    if (frames > kMaxLimFrames) frames = kMaxLimFrames;
    if (frames != limDelayFrames_) {
        limDelayFrames_ = frames;
        ClearLimiter();
    }
}

void DspBus::ClearLimiter() {
    const size_t d = static_cast<size_t>(limDelayFrames_ > 0 ? limDelayFrames_ : 1);
    std::fill(limDelay_.begin(), limDelay_.begin() + static_cast<std::ptrdiff_t>(d * 2u), 0.f);
    std::fill(limGainRing_.begin(), limGainRing_.begin() + static_cast<std::ptrdiff_t>(d), 1.f);
    limGainSum_ = static_cast<double>(d);
    limNonUnity_ = 0;
    limRelGain_ = 1.f;
    limDqHead_ = 0;
    limDqSize_ = 0;
    limPos_ = 0;
}

void DspBus::Process(const float* in, int inFrames, float* out, int outFrames, int channels) {
    if (outFrames <= 0 || channels <= 0) return;
    publishedCountIn_.store(count_in_beats_left_ > 0, std::memory_order_release);

    if (targetUnity_ && inFrames == outFrames && RampsSettled()) {
        const size_t samples = static_cast<size_t>(outFrames) * static_cast<size_t>(channels);
        if (in != out) std::memcpy(out, in, samples * sizeof(float));
        spectrum_.Write(out, outFrames, channels, params_.sampleRate);  // R8.1-07 (unity bus)
        return;
    }

    fronts_[active_].Process(in, inFrames, out, outFrames, channels);
    ProcessPostStretch(out, outFrames, channels);
}

void DspBus::ProcessPostStretch(float* io, int frames, int channels) {
    // EQ (+ preamp), ramped coefficients, state kept across changes.
    RampedStereoBiquad* eq = eq_[eqCur_];
    LinearRamp& eqPre = eqPre_[eqCur_];
    int lastBand = -1;
    for (int b = 0; b < DspParams::kMaxEqBands; ++b) {
        if (!eq[b].idle()) lastBand = b;
    }
    if (eqFadeLen_ > 0) {
        // R12-15 swap: old chain (own state, own preamp) and new chain on the same
        // input, crossfaded over eqFadeLen_ frames; the new chain alone after that.
        RampedStereoBiquad* old = eq_[1 - eqCur_];
        LinearRamp& oldPre = eqPre_[1 - eqCur_];
        int lastOld = -1;
        for (int b = 0; b < DspParams::kMaxEqBands; ++b) {
            if (!old[b].idle()) lastOld = b;
        }
        const float invLen = 1.f / static_cast<float>(eqFadeLen_);
        for (int i = 0; i < frames; ++i) {
            const bool fading = eqFadePos_ < eqFadeLen_;
            float gOut = 0.f, gIn = 1.f;
            if (fading) EqSwapGains(static_cast<float>(eqFadePos_) * invLen, &gOut, &gIn);
            if (channels == 1) {
                const float x = io[i];
                float n = x * eqPre.Next();
                for (int b = 0; b <= lastBand; ++b) eq[b].processMono(n);
                if (fading) {
                    float o = x * oldPre.Next();
                    for (int b = 0; b <= lastOld; ++b) old[b].processMono(o);
                    n = o * gOut + n * gIn;
                }
                io[i] = n;
            } else {
                float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
                const float pn = eqPre.Next();
                float L = frame[0] * pn;
                float R = frame[1] * pn;
                for (int b = 0; b <= lastBand; ++b) eq[b].processFrame(L, R);
                if (fading) {
                    const float po = oldPre.Next();
                    float oL = frame[0] * po;
                    float oR = frame[1] * po;
                    for (int b = 0; b <= lastOld; ++b) old[b].processFrame(oL, oR);
                    L = oL * gOut + L * gIn;
                    R = oR * gOut + R * gIn;
                }
                frame[0] = L;
                frame[1] = R;
            }
            if (fading) ++eqFadePos_;
        }
        if (eqFadePos_ >= eqFadeLen_) {
            RetireOldEq();
            PublishUnity();
        }
    } else if (lastBand >= 0 || !eqPre.At(1.f)) {
        for (int i = 0; i < frames; ++i) {
            const float pre = eqPre.Next();
            if (channels == 1) {
                float s = io[i] * pre;
                for (int b = 0; b <= lastBand; ++b) eq[b].processMono(s);
                io[i] = s;
            } else {
                float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
                float L = frame[0] * pre;
                float R = frame[1] * pre;
                for (int b = 0; b <= lastBand; ++b) eq[b].processFrame(L, R);
                frame[0] = L;
                frame[1] = R;
            }
        }
    }

    // Reverb after EQ, before spatial.
    if (reverb_.IsActive()) {
        reverb_.Process(io, frames, channels);
    }

    // Spatial (§8.1): stereo width → balance → mono. Isolation already ran pre-RG.
    const bool spatialIdle = width_.At(1.f) && balL_.At(1.f) && balR_.At(1.f) && mono_.At(0.f);
    if (channels >= 2 && !spatialIdle) {
        for (int i = 0; i < frames; ++i) {
            float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
            float L = frame[0];
            float R = frame[1];
            const float w = width_.Next();
            if (w != 1.f) {
                const float m = 0.5f * (L + R);
                const float s = 0.5f * (L - R) * w;
                L = m + s;
                R = m - s;
            }
            L *= balL_.Next();
            R *= balR_.Next();
            const float mo = mono_.Next();
            if (mo != 0.f) {
                const float m = 0.5f * (L + R);
                L += mo * (m - L);
                R += mo * (m - R);
            }
            frame[0] = L;
            frame[1] = R;
        }
    } else if (!spatialIdle) {
        // Spatial stages are stereo-only; a mono bus lands them immediately.
        width_.Snap(width_.target);
        balL_.Snap(balL_.target);
        balR_.Snap(balR_.target);
        mono_.Snap(mono_.target);
    }

    // R8.1-07 spectrum tap: post EQ/reverb/spatial, pre limiter/metronome/output gain (BN-213).
    spectrum_.Write(io, frames, channels, params_.sampleRate);

    // Music-only lookahead limiter (§8.8), then the click bus (R8.1-11).
    if (params_.limiterOn) {
        ProcessLimiter(io, frames, channels);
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

    // Output gain (duck / fades / ramps, ≤ unity) then the non-disableable safety clip.
    const size_t total = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    if (!outGain_.At(1.f)) {
        for (int i = 0; i < frames; ++i) {
            const float g = outGain_.Next();
            float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
            for (int c = 0; c < channels; ++c) frame[c] *= g;
        }
    }
    // Lowest ceiling this buffer saw (the ramp is linear, so an endpoint): dither
    // never lifts a sample above it (R21.3-04 sample peak ≤ ceiling after dither).
    const float ceilingStart = ceiling_.cur;
    if (ceiling_.Settled()) {
        const float c = ceiling_.cur;
        for (size_t i = 0; i < total; ++i) io[i] = Clamp(io[i], -c, c);
    } else {
        for (int i = 0; i < frames; ++i) {
            const float c = ceiling_.Next();
            float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
            for (int ch = 0; ch < channels; ++ch) frame[ch] = Clamp(frame[ch], -c, c);
        }
    }

    const int bits = deliveredBits_.load(std::memory_order_relaxed);
    if (params_.ditherOn && (bits == 16 || bits == 24)) {
        ProcessDither(io, frames, channels, bits, std::min(ceilingStart, ceiling_.cur));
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
        const float s = SoftClipClick(amp * std::sin(twoPi * hz * (phaseMs * 0.001f)));
        for (int c = 0; c < channels; ++c) {
            io[i * channels + c] += s;
        }
    }
}

/**
 * Lookahead peak limiter with a hard ceiling guarantee (§8.8, R8.8-05).
 *
 * For input frame n the required gain is r[n] = min(1, ceiling / peak[n]).
 *  1. A sliding-window maximum over the last D+1 peaks (monotonic deque) gives
 *     gt[n] = min r over [n−D, n], so gt ≤ r[k] for every n in [k, k+D].
 *  2. A release smoother only ever moves up slowly and follows decreases at once,
 *     so its output never exceeds gt.
 *  3. A length-D box average of that gain, applied to the D-delayed signal,
 *     covers gains [k+1, k+D] when frame k leaves the delay — all ≤ r[k].
 * The attack is therefore a linear ramp that completes within the lookahead,
 * the ceiling holds by construction, and with no peak above the ceiling in the
 * window the gain is exactly 1.0 (bit-transparent after the delay).
 */
void DspBus::ProcessLimiter(float* io, int frames, int channels) {
    const int D = limDelayFrames_;
    if (D <= 0) return;
    const float sr = static_cast<float>(params_.sampleRate > 0 ? params_.sampleRate : 48000);
    const float rel = 1.f - std::exp(-1.f / (0.001f * kLimiterReleaseMs * sr));
    const int dqCap = static_cast<int>(limDqIdx_.size());
    const double invD = 1.0 / static_cast<double>(D);

    for (int i = 0; i < frames; ++i) {
        float* frame = io + static_cast<size_t>(i) * static_cast<size_t>(channels);
        const float L = frame[0];
        const float R = channels >= 2 ? frame[1] : L;
        const float peak = std::max(FastAbs(L), FastAbs(R));
        const float ceiling = ceiling_.cur;

        // 1. window max over [n − D, n].
        while (limDqSize_ > 0) {
            const int back = (limDqHead_ + limDqSize_ - 1) % dqCap;
            if (limDqVal_[static_cast<size_t>(back)] > peak) break;
            --limDqSize_;
        }
        const int slot = (limDqHead_ + limDqSize_) % dqCap;
        limDqIdx_[static_cast<size_t>(slot)] = limPos_;
        limDqVal_[static_cast<size_t>(slot)] = peak;
        ++limDqSize_;
        while (limDqIdx_[static_cast<size_t>(limDqHead_)] < limPos_ - D) {
            limDqHead_ = (limDqHead_ + 1) % dqCap;
            --limDqSize_;
        }
        const float windowMax = limDqVal_[static_cast<size_t>(limDqHead_)];
        const float gt = windowMax > ceiling ? ceiling / windowMax : 1.f;

        // 2. release smoothing (never above gt).
        if (gt < limRelGain_) {
            limRelGain_ = gt;
        } else {
            limRelGain_ += (gt - limRelGain_) * rel;
            if (gt == 1.f && limRelGain_ > 0.999999f) limRelGain_ = 1.f;
            if (limRelGain_ > gt) limRelGain_ = gt;
        }

        // 3. box average over the last D gains.
        const int ring = static_cast<int>(limPos_ % D);
        const float old = limGainRing_[static_cast<size_t>(ring)];
        limGainRing_[static_cast<size_t>(ring)] = limRelGain_;
        limGainSum_ += static_cast<double>(limRelGain_) - static_cast<double>(old);
        limNonUnity_ += (limRelGain_ != 1.f ? 1 : 0) - (old != 1.f ? 1 : 0);
        float g = 1.f;
        if (limNonUnity_ > 0) {
            g = static_cast<float>(limGainSum_ * invD);
            if (g > 1.f) g = 1.f;
        } else {
            limGainSum_ = static_cast<double>(D);  // re-anchor: no drift across bursts
        }

        // Delay line read-before-write: emits frame n − D.
        const size_t base = static_cast<size_t>(ring) * 2u;
        const float dL = limDelay_[base];
        const float dR = limDelay_[base + 1];
        limDelay_[base] = L;
        limDelay_[base + 1] = R;
        if (g == 1.f) {
            frame[0] = dL;
            if (channels >= 2) frame[1] = dR;
        } else {
            frame[0] = dL * g;
            if (channels >= 2) frame[1] = dR * g;
        }
        for (int c = 2; c < channels; ++c) frame[c] *= g;
        ++limPos_;
    }
}

void DspBus::ProcessDither(float* io, int frames, int channels, int bits, float ceiling) {
    // TPDF: two uniforms → triangular PDF over (−1, 1) LSB, round to nearest, in double
    // (BN-200). Clamped to the ceiling's grid so dither cannot exceed it (R21.3-04).
    double scale = 0.0, lo = 0.0, hi = 0.0;
    TpdfDither::Limits(bits, ceiling, &scale, &lo, &hi);
    const size_t n = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    for (size_t i = 0; i < n; ++i) io[i] = dither_.Quantize(io[i], scale, lo, hi);
}

// --- Free functions ----------------------------------------------------------

void DspConfigureNext(const DspParams& params) {
    DspBus::Instance().ConfigureNext(params);
}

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
