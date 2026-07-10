#include "trackforge_engine.h"

#include <cstring>

namespace trackforge {

void DspProcessUnity(const float* in, float* out, int frames, int channels) {
    if (frames <= 0 || channels <= 0) return;
    if (in == out) return;
    const size_t samples = static_cast<size_t>(frames) * static_cast<size_t>(channels);
    std::memcpy(out, in, samples * sizeof(float));
}

void DspProcessBus(const float* in, float* out, int frames, int channels) {
    // §8.1 chain (trim → RG → stretch → EQ → reverb → spatial → limiter → dither)
    // is identity until those stages are parameterised. Keeping a single entry point
    // means later stages insert here without changing the Oboe callback shape.
    DspProcessUnity(in, out, frames, channels);
}

}  // namespace trackforge
