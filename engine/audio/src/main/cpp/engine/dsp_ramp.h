#pragma once

namespace trackforge {

/** Linear parameter ramp with an exact landing on the target (§8.3 smoothing). */
struct LinearRamp {
    float cur = 0.f;
    float target = 0.f;
    float step = 0.f;
    int remaining = 0;

    void Snap(float v) {
        cur = target = v;
        step = 0.f;
        remaining = 0;
    }
    void SetTarget(float t, int samples) {
        if (t == target) return;
        target = t;
        if (samples <= 1 || cur == t) {
            cur = t;
            remaining = 0;
            step = 0.f;
            return;
        }
        step = (t - cur) / static_cast<float>(samples);
        remaining = samples;
    }
    float Next() {
        if (remaining > 0) {
            if (--remaining == 0) cur = target;
            else cur += step;
        }
        return cur;
    }
    bool Settled() const { return remaining == 0; }
    /** Settled exactly on [v]: the stage it drives can be hard-bypassed. */
    bool At(float v) const { return remaining == 0 && cur == v; }
};

}  // namespace trackforge
