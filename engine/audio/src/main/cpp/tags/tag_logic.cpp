#include "tag_logic.h"

#include <algorithm>
#include <cstring>

namespace trackforge::tags {

int mapTrackForgePopm(int byte) {
    if (byte <= 0) return 0;
    if (byte > 255) byte = 255;
    // round(byte × 10 / 255), half-up, in integers.
    int r = (byte * 10 * 2 + 255) / (255 * 2);
    return std::clamp(r, 1, 10);
}

int mapWmpPopm(int byte) {
    if (byte <= 0) return 0;
    if (byte <= 31) return 2;
    if (byte <= 95) return 4;
    if (byte <= 159) return 6;
    if (byte <= 223) return 8;
    return 10;
}

int selectPopmRating(const std::vector<PopmFrame>& frames) {
    if (frames.empty()) return -1;
    for (const auto& f : frames) {
        if (f.email == kTrackForgePopmEmail) return mapTrackForgePopm(f.rating);
    }
    for (const auto& f : frames) {
        if (f.email == kWmpPopmEmail) return mapWmpPopm(f.rating);
    }
    int best = 0;
    for (const auto& f : frames) best = std::max(best, mapWmpPopm(f.rating));
    return best;
}

namespace {

uint32_t be24(const uint8_t* p) { return (uint32_t(p[0]) << 16) | (uint32_t(p[1]) << 8) | p[2]; }

uint64_t be64(const uint8_t* p) {
    uint64_t v = 0;
    for (int i = 0; i < 8; ++i) v = (v << 8) | p[i];
    return v;
}

constexpr int kStreamInfo = 0;
constexpr int kCueSheet = 5;
constexpr size_t kCueHeaderBytes = 128 + 8 + 259 + 1;  // catalog, lead-in, flags+reserved, count
constexpr size_t kCueTrackBytes = 8 + 1 + 12 + 14 + 1;  // offset, number, ISRC, flags, count
constexpr size_t kCueIndexBytes = 12;
/** A CUESHEET block holds at most 100 tracks × 100 indices; anything bigger is garbage. */
constexpr uint32_t kMaxCueBlock = kCueHeaderBytes + 100 * (kCueTrackBytes + 100 * kCueIndexBytes);

bool parseCueBlock(const uint8_t* b, size_t len, FlacCueSheet& out) {
    if (len < kCueHeaderBytes) return false;
    out.isCd = (b[128 + 8] & 0x80) != 0;
    const int count = b[kCueHeaderBytes - 1];
    size_t pos = kCueHeaderBytes;
    for (int t = 0; t < count; ++t) {
        if (pos + kCueTrackBytes > len) return false;
        FlacCueTrack track;
        track.offsetSamples = be64(b + pos);
        track.number = b[pos + 8];
        track.isAudio = (b[pos + 9 + 12] & 0x80) == 0;
        const int indices = b[pos + kCueTrackBytes - 1];
        pos += kCueTrackBytes;
        for (int i = 0; i < indices; ++i) {
            if (pos + kCueIndexBytes > len) return false;
            FlacCueIndex idx;
            idx.offsetSamples = be64(b + pos);
            idx.number = b[pos + 8];
            track.indices.push_back(idx);
            pos += kCueIndexBytes;
        }
        out.tracks.push_back(std::move(track));
    }
    return true;
}

}  // namespace

FlacCueSheet parseFlacCueSheet(const ReadAt& read) {
    FlacCueSheet sheet;
    uint64_t pos = 0;
    uint8_t hdr[10];
    if (!read(0, hdr, 10)) return sheet;
    // A FLAC file may start with an ID3v2 tag (not spec, but common): skip it.
    if (std::memcmp(hdr, "ID3", 3) == 0) {
        const uint32_t size = (uint32_t(hdr[6] & 0x7f) << 21) | (uint32_t(hdr[7] & 0x7f) << 14) |
                              (uint32_t(hdr[8] & 0x7f) << 7) | uint32_t(hdr[9] & 0x7f);
        pos = 10 + uint64_t(size) + ((hdr[5] & 0x10) ? 10 : 0);
        if (!read(pos, hdr, 4)) return sheet;
    }
    if (std::memcmp(hdr, "fLaC", 4) != 0) return sheet;
    pos += 4;

    bool haveCue = false;
    FlacCueSheet parsed;
    for (int guard = 0; guard < 4096; ++guard) {
        uint8_t bh[4];
        if (!read(pos, bh, 4)) break;
        const bool last = (bh[0] & 0x80) != 0;
        const int type = bh[0] & 0x7f;
        const uint32_t len = be24(bh + 1);
        pos += 4;
        if (type == kStreamInfo && len >= 18) {
            uint8_t si[18];
            if (!read(pos, si, 18)) return sheet;
            parsed.sampleRate = (uint32_t(si[10]) << 12) | (uint32_t(si[11]) << 4) | (si[12] >> 4);
            parsed.totalSamples = (uint64_t(si[13] & 0x0f) << 32) | (uint64_t(si[14]) << 24) |
                                  (uint64_t(si[15]) << 16) | (uint64_t(si[16]) << 8) | si[17];
        } else if (type == kCueSheet && !haveCue && len <= kMaxCueBlock) {
            std::vector<uint8_t> block(len);
            if (len > 0 && !read(pos, block.data(), len)) return sheet;
            FlacCueSheet candidate;
            if (parseCueBlock(block.data(), block.size(), candidate)) {
                parsed.isCd = candidate.isCd;
                parsed.tracks = std::move(candidate.tracks);
                haveCue = true;
            }
        }
        pos += len;
        if (last) break;
    }
    if (haveCue) {
        parsed.found = true;
        return parsed;
    }
    return sheet;
}

FlacCueSheet parseFlacCueSheet(const uint8_t* data, size_t size) {
    return parseFlacCueSheet([data, size](uint64_t offset, uint8_t* dst, size_t len) {
        if (offset > size || len > size - offset) return false;
        std::memcpy(dst, data + offset, len);
        return true;
    });
}

std::vector<CueChildTiming> cueChildTimings(const FlacCueSheet& sheet) {
    std::vector<CueChildTiming> out;
    if (!sheet.found || sheet.sampleRate == 0) return out;
    // FLAC caps total samples at 36 bits; anything larger is a corrupt offset, and keeping
    // offsets below this bound also keeps "samples × 1000" far from uint64 overflow.
    constexpr uint64_t kMaxSamples = (1ULL << 36);
    std::vector<int> seen;
    for (const auto& t : sheet.tracks) {
        if (t.number == 170 || t.number == 255 || t.number <= 0 || !t.isAudio) continue;
        // A repeated TRACK number would collide on the child identity (relPath, cueTrackNo).
        if (std::find(seen.begin(), seen.end(), t.number) != seen.end()) continue;
        uint64_t rel = 0;
        const FlacCueIndex* chosen = nullptr;
        for (const auto& idx : t.indices) {
            if (idx.number == 1) { chosen = &idx; break; }
        }
        if (chosen == nullptr && !t.indices.empty()) chosen = &t.indices.front();
        if (chosen != nullptr) rel = chosen->offsetSamples;
        if (t.offsetSamples >= kMaxSamples || rel >= kMaxSamples) continue;
        const uint64_t samples = t.offsetSamples + rel;
        // A start at or past the end of a stream of known length is garbage, not a child.
        if (sheet.totalSamples > 0 && samples >= sheet.totalSamples) continue;
        seen.push_back(t.number);
        out.push_back({t.number, static_cast<int64_t>(samples * 1000ULL / sheet.sampleRate)});
    }
    std::stable_sort(out.begin(), out.end(), [](const CueChildTiming& a, const CueChildTiming& b) {
        return a.startMs < b.startMs;
    });
    return out;
}

}  // namespace trackforge::tags
