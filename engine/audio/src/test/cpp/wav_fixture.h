#pragma once
// Small generated WAV fixtures for the offline render harness (§21.3 / §21.4).
// Samples come from a caller-supplied generator so tests know every decoded value.
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <functional>
#include <unistd.h>
#include <vector>

#if defined(_WIN32) && !defined(O_BINARY)
#define O_BINARY 0x8000
#endif
#if !defined(O_BINARY)
#define O_BINARY 0
#endif

namespace fixture {

/** PCM integer formats (16/24/32) or IEEE float (bits 32 + isFloat). */
struct WavFormat {
    int bits = 16;
    bool isFloat = false;
    int channels = 2;
    int rate = 48000;
};

/**
 * Write a canonical RIFF/WAVE file. [gen](frame, channel) returns the integer
 * sample for PCM formats; for float, gen returns the value × 2^24 (so tests
 * still reason in integers) and it is stored as gen / 2^24.
 */
inline bool WriteWav(const char* path, const WavFormat& fmt, int64_t frames,
                     const std::function<int32_t(int64_t, int)>& gen) {
    FILE* f = std::fopen(path, "wb");
    if (!f) return false;
    const int bytes = fmt.bits / 8;
    const uint32_t blockAlign = static_cast<uint32_t>(fmt.channels * bytes);
    const uint32_t dataLen = static_cast<uint32_t>(frames) * blockAlign;
    auto u16 = [&](uint16_t v) { std::fwrite(&v, 2, 1, f); };
    auto u32 = [&](uint32_t v) { std::fwrite(&v, 4, 1, f); };
    std::fwrite("RIFF", 4, 1, f);
    u32(dataLen + 36);
    std::fwrite("WAVEfmt ", 8, 1, f);
    u32(16);
    u16(fmt.isFloat ? 3 : 1);
    u16(static_cast<uint16_t>(fmt.channels));
    u32(static_cast<uint32_t>(fmt.rate));
    u32(static_cast<uint32_t>(fmt.rate) * blockAlign);
    u16(static_cast<uint16_t>(blockAlign));
    u16(static_cast<uint16_t>(fmt.bits));
    std::fwrite("data", 4, 1, f);
    u32(dataLen);
    std::vector<uint8_t> row(blockAlign);
    for (int64_t i = 0; i < frames; ++i) {
        for (int c = 0; c < fmt.channels; ++c) {
            const int32_t v = gen(i, c);
            uint8_t* p = row.data() + c * bytes;
            if (fmt.isFloat) {
                const float fv = static_cast<float>(v) / 16777216.f;
                std::memcpy(p, &fv, 4);
            } else {
                for (int b = 0; b < bytes; ++b) p[b] = static_cast<uint8_t>((static_cast<uint32_t>(v) >> (8 * b)) & 0xFF);
            }
        }
        std::fwrite(row.data(), blockAlign, 1, f);
    }
    std::fclose(f);
    return true;
}

/** Exact float the decoder produces for integer sample [v] of [fmt]. */
inline float Expected(const WavFormat& fmt, int32_t v) {
    if (fmt.isFloat) return static_cast<float>(v) / 16777216.f;
    if (fmt.bits == 16) return static_cast<float>(v) / 32768.f;
    if (fmt.bits == 24) return static_cast<float>(v) / 8388608.f;
    return static_cast<float>(v) / 2147483648.f;
}

inline int OpenRead(const char* path) { return ::open(path, O_RDONLY | O_BINARY); }

/** Deterministic xorshift for "random" fixture content. */
struct Rng {
    uint32_t s;
    explicit Rng(uint32_t seed) : s(seed ? seed : 1u) {}
    uint32_t Next() { s ^= s << 13; s ^= s >> 17; s ^= s << 5; return s; }
};

}  // namespace fixture
