#pragma once

#include <cmath>
#include <cstddef>
#include <cstdint>

namespace trackforge {

/** §8.7: loop wrap is sample-accurate with a 5 ms internal equal-power crossfade. */
inline constexpr int64_t kLoopXfadeMs = 5;

inline int64_t LoopXfadeFrames(int sample_rate, int64_t loop_length_frames) {
    if (sample_rate <= 0) return 0;
    int64_t raw = (static_cast<int64_t>(sample_rate) * kLoopXfadeMs) / 1000;
    int64_t half = loop_length_frames / 2;
    if (half < 0) half = 0;
    if (raw > half) raw = half;
    return raw < 0 ? 0 : raw;
}

inline void LoopXfadeGains(float t, float* g_out, float* g_in) {
    if (t < 0.f) t = 0.f;
    if (t > 1.f) t = 1.f;
    // Equal-power: cos/sin of 0…π/2. t=0 is fully outgoing, t=1 is fully incoming.
    const float a = t * 1.5707963267948966f;
    *g_out = std::cos(a);
    *g_in = std::sin(a);
}

/**
 * Mix [frames] of interleaved [io] (outgoing, near loop end) with [incoming]
 * (loop start, same length). [xfade_index] is the first frame's offset into
 * the 5 ms window; [xfade_total] is the window length in frames.
 */
inline void MixLoopXfade(
    float* io,
    const float* incoming,
    int frames,
    int channels,
    int64_t xfade_index,
    int64_t xfade_total) {
    if (!io || frames <= 0 || channels <= 0 || xfade_total <= 0) return;
    for (int i = 0; i < frames; ++i) {
        float t = static_cast<float>(xfade_index + i) / static_cast<float>(xfade_total);
        float g_out = 1.f;
        float g_in = 0.f;
        LoopXfadeGains(t, &g_out, &g_in);
        for (int c = 0; c < channels; ++c) {
            const size_t idx =
                static_cast<size_t>(i) * static_cast<size_t>(channels) + static_cast<size_t>(c);
            const float in = incoming ? incoming[idx] : 0.f;
            io[idx] = io[idx] * g_out + in * g_in;
        }
    }
}

}  // namespace trackforge
