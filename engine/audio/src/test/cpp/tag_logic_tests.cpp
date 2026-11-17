// Host tests for the TagLib-independent half of the scan-time tag reader (§5, §15, §21.3):
// POPM rating selection/mapping (R15-25 table) and the FLAC CUESHEET block parser that feeds
// embedded cue children (R5-34).
#include "tag_logic.h"

#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

using namespace trackforge::tags;

namespace {

int failures = 0;
#define CHECK(x) do { if (!(x)) { std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #x); ++failures; } } while (0)

// --- POPM --------------------------------------------------------------------------------------

void TestTrackForgePopmMapping() {
    CHECK(mapTrackForgePopm(0) == 0);
    CHECK(mapTrackForgePopm(1) == 1);     // min 1 for any non-zero byte
    CHECK(mapTrackForgePopm(13) == 1);    // 0.51 → 1
    CHECK(mapTrackForgePopm(38) == 1);    // 1.49 → 1
    CHECK(mapTrackForgePopm(39) == 2);    // 1.53 → 2
    CHECK(mapTrackForgePopm(128) == 5);   // 5.02
    CHECK(mapTrackForgePopm(255) == 10);
    // Lossless round-trip of the write table byte = round(r × 25.5) (R15-35).
    for (int r = 1; r <= 10; ++r) {
        const int byte = (r * 51 + 1) / 2;  // round(r × 25.5) half-up
        CHECK(mapTrackForgePopm(byte) == r);
    }
}

void TestWmpPopmMapping() {
    CHECK(mapWmpPopm(0) == 0);
    CHECK(mapWmpPopm(1) == 2);
    CHECK(mapWmpPopm(31) == 2);
    CHECK(mapWmpPopm(32) == 4);
    CHECK(mapWmpPopm(64) == 4);
    CHECK(mapWmpPopm(95) == 4);
    CHECK(mapWmpPopm(96) == 6);
    CHECK(mapWmpPopm(128) == 6);
    CHECK(mapWmpPopm(159) == 6);
    CHECK(mapWmpPopm(160) == 8);
    CHECK(mapWmpPopm(196) == 8);
    CHECK(mapWmpPopm(223) == 8);
    CHECK(mapWmpPopm(224) == 10);
    CHECK(mapWmpPopm(255) == 10);
}

void TestPopmSelectionOrder() {
    CHECK(selectPopmRating({}) == -1);
    // TrackForge frame wins even over a higher WMP value, and keeps half-stars.
    CHECK(selectPopmRating({{kWmpPopmEmail, 255}, {kTrackForgePopmEmail, 77}, {"x@y", 255}}) == 3);
    // A TrackForge frame of 0 means unrated, not "fall through".
    CHECK(selectPopmRating({{kTrackForgePopmEmail, 0}, {kWmpPopmEmail, 255}}) == 0);
    // WMP next.
    CHECK(selectPopmRating({{"users@musicbrainz.org", 255}, {kWmpPopmEmail, 64}}) == 4);
    // Otherwise the highest of the rest.
    CHECK(selectPopmRating({{"a@b", 40}, {"c@d", 200}, {"", 10}}) == 8);
    CHECK(selectPopmRating({{"a@b", 0}}) == 0);
}

// --- FLAC CUESHEET -----------------------------------------------------------------------------

void put24(std::vector<uint8_t>& v, uint32_t x) {
    v.push_back(uint8_t(x >> 16)); v.push_back(uint8_t(x >> 8)); v.push_back(uint8_t(x));
}
void put64(std::vector<uint8_t>& v, uint64_t x) {
    for (int i = 7; i >= 0; --i) v.push_back(uint8_t(x >> (i * 8)));
}

std::vector<uint8_t> streamInfo(uint32_t rate, uint64_t total) {
    std::vector<uint8_t> si(18, 0);
    si[10] = uint8_t(rate >> 12);
    si[11] = uint8_t(rate >> 4);
    si[12] = uint8_t(((rate & 0x0f) << 4) | (1 << 1) | 0);  // 2 channels, bps high bit 0
    si[13] = uint8_t((15 << 4) | ((total >> 32) & 0x0f));  // 16 bits per sample
    si[14] = uint8_t(total >> 24);
    si[15] = uint8_t(total >> 16);
    si[16] = uint8_t(total >> 8);
    si[17] = uint8_t(total);
    return si;
}

struct T { int number; uint64_t offset; bool audio; std::vector<std::pair<int, uint64_t>> idx; };

std::vector<uint8_t> cueBlock(bool cd, const std::vector<T>& tracks) {
    std::vector<uint8_t> b(128, 0);           // media catalog number
    put64(b, cd ? 88200 : 0);                 // lead-in
    std::vector<uint8_t> flags(259, 0);
    if (cd) flags[0] = 0x80;
    b.insert(b.end(), flags.begin(), flags.end());
    b.push_back(uint8_t(tracks.size()));
    for (const auto& t : tracks) {
        put64(b, t.offset);
        b.push_back(uint8_t(t.number));
        for (int i = 0; i < 12; ++i) b.push_back(0);  // ISRC
        std::vector<uint8_t> tf(14, 0);
        if (!t.audio) tf[0] = 0x80;
        b.insert(b.end(), tf.begin(), tf.end());
        b.push_back(uint8_t(t.idx.size()));
        for (const auto& [n, off] : t.idx) {
            put64(b, off);
            b.push_back(uint8_t(n));
            b.push_back(0); b.push_back(0); b.push_back(0);
        }
    }
    return b;
}

void appendBlock(std::vector<uint8_t>& f, int type, bool last, const std::vector<uint8_t>& body) {
    f.push_back(uint8_t((last ? 0x80 : 0) | type));
    put24(f, uint32_t(body.size()));
    f.insert(f.end(), body.begin(), body.end());
}

std::vector<uint8_t> flacFile(const std::vector<std::pair<int, std::vector<uint8_t>>>& blocks, bool id3 = false) {
    std::vector<uint8_t> f;
    if (id3) {
        const char hdr[] = {'I', 'D', '3', 4, 0, 0, 0, 0, 0, 20};
        f.insert(f.end(), hdr, hdr + 10);
        f.insert(f.end(), 20, 0);
    }
    const char magic[] = {'f', 'L', 'a', 'C'};
    f.insert(f.end(), magic, magic + 4);
    for (size_t i = 0; i < blocks.size(); ++i) appendBlock(f, blocks[i].first, i + 1 == blocks.size(), blocks[i].second);
    f.insert(f.end(), 64, 0xff);  // "audio frames"
    return f;
}

void TestCdCueSheet() {
    // CD-DA: offsets are multiples of 588 samples (one CD frame) at 44.1 kHz.
    const auto cue = cueBlock(true, {
        {1, 0, true, {{1, 0}}},
        {2, 588 * 75 * 200, true, {{0, 0}, {1, 588 * 75 * 2}}},  // 200 s, pregap 2 s → 202 s
        {3, 588 * 75 * 400 + 588 * 10, true, {{1, 0}}},          // 400 s + 10 frames
        {170, 588 * 75 * 600, true, {}},                          // lead-out
    });
    const auto file = flacFile({{0, streamInfo(44100, 588ULL * 75 * 600)}, {4, std::vector<uint8_t>(40, 0)}, {5, cue}});
    const auto sheet = parseFlacCueSheet(file.data(), file.size());
    CHECK(sheet.found);
    CHECK(sheet.isCd);
    CHECK(sheet.sampleRate == 44100);
    CHECK(sheet.totalSamples == 588ULL * 75 * 600);
    CHECK(sheet.tracks.size() == 4);
    const auto kids = cueChildTimings(sheet);
    CHECK(kids.size() == 3);  // lead-out dropped
    CHECK(kids[0].number == 1 && kids[0].startMs == 0);
    CHECK(kids[1].number == 2 && kids[1].startMs == 202000);  // INDEX 01, not INDEX 00
    CHECK(kids[2].number == 3 && kids[2].startMs == 400133);  // 10 frames = 133.33 ms
}

void TestNonCdHiResSheetAndId3Prefix() {
    // Non-CD sheet at 96 kHz, lead-out 255, data track ignored, file has a leading ID3v2 tag.
    const auto cue = cueBlock(false, {
        {1, 0, true, {{1, 0}}},
        {2, 96000 * 61 + 48, true, {{1, 0}}},  // 61.0005 s → 61000 ms (floor)
        {3, 96000 * 90, false, {{1, 0}}},      // data track
        {255, 96000 * 120, true, {}},
    });
    const auto file = flacFile({{0, streamInfo(96000, 96000ULL * 120)}, {5, cue}}, /*id3=*/true);
    const auto sheet = parseFlacCueSheet(file.data(), file.size());
    CHECK(sheet.found);
    CHECK(!sheet.isCd);
    CHECK(sheet.sampleRate == 96000);
    const auto kids = cueChildTimings(sheet);
    CHECK(kids.size() == 2);
    CHECK(kids[1].number == 2 && kids[1].startMs == 61000);
}

void TestNoCueSheetOrNotFlac() {
    const auto plain = flacFile({{0, streamInfo(44100, 1000)}, {1, std::vector<uint8_t>(16, 0)}});
    CHECK(!parseFlacCueSheet(plain.data(), plain.size()).found);
    const std::vector<uint8_t> mp3 = {'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0, 0xff, 0xfb, 0x90, 0x00};
    CHECK(!parseFlacCueSheet(mp3.data(), mp3.size()).found);
    CHECK(!parseFlacCueSheet(nullptr, 0).found);
}

void TestTruncatedAndCorruptBlocksAreRejected() {
    auto cue = cueBlock(false, {{1, 0, true, {{1, 0}}}, {2, 44100 * 5, true, {{1, 0}}}});
    // Claim 9 tracks but carry 2: the parser must reject rather than read past the block.
    cue[128 + 8 + 259] = 9;
    const auto lying = flacFile({{0, streamInfo(44100, 44100 * 10)}, {5, cue}});
    CHECK(!parseFlacCueSheet(lying.data(), lying.size()).found);

    // Block header claims more bytes than the file holds.
    auto good = flacFile({{0, streamInfo(44100, 44100 * 10)},
                          {5, cueBlock(false, {{1, 0, true, {{1, 0}}}})}});
    good.resize(60);
    CHECK(!parseFlacCueSheet(good.data(), good.size()).found);
}

void TestSkipsLargeBlocksWithoutReadingThem() {
    // A 1 MB PICTURE block before the cue: the ReadAt overload must only touch headers there.
    const auto cue = cueBlock(false, {{1, 0, true, {{1, 0}}}, {2, 48000 * 3, true, {{1, 0}}}});
    auto file = flacFile({{0, streamInfo(48000, 48000 * 10)}, {6, std::vector<uint8_t>(1 << 20, 0x55)}, {5, cue}});
    size_t bytesRead = 0;
    const auto sheet = parseFlacCueSheet([&](uint64_t off, uint8_t* dst, size_t len) {
        if (off > file.size() || len > file.size() - off) return false;
        bytesRead += len;
        std::memcpy(dst, file.data() + off, len);
        return true;
    });
    CHECK(sheet.found);
    CHECK(cueChildTimings(sheet).size() == 2);
    CHECK(cueChildTimings(sheet)[1].startMs == 3000);
    CHECK(bytesRead < 4096);
}

void TestTimingsWithoutSampleRateAreEmpty() {
    FlacCueSheet s;
    s.found = true;
    s.tracks.push_back({1, 0, true, {{1, 0}}});
    CHECK(cueChildTimings(s).empty());
}

// --- Parser hardening (review) ------------------------------------------------------------------

std::vector<uint8_t> sampleCueFile() {
    const auto cue = cueBlock(true, {
        {1, 0, true, {{1, 0}}},
        {2, 588 * 75 * 100, true, {{0, 0}, {1, 588 * 75}}},
        {170, 588 * 75 * 300, true, {}},
    });
    return flacFile({{0, streamInfo(44100, 588ULL * 75 * 300)}, {5, cue}});
}

bool sane(const FlacCueSheet& s) {
    if (!s.found) return true;
    if (s.tracks.size() > 255) return false;
    for (const auto& t : s.tracks) if (t.indices.size() > 255) return false;
    for (const auto& c : cueChildTimings(s)) if (c.startMs < 0 || c.number <= 0) return false;
    return true;
}

void TestEveryTruncationIsSafe() {
    const auto file = sampleCueFile();
    for (size_t n = 0; n <= file.size(); ++n) {
        // Exact-size heap copy so an over-read lands outside the allocation.
        std::vector<uint8_t> cut(file.begin(), file.begin() + static_cast<long>(n));
        const auto s = parseFlacCueSheet(cut.empty() ? nullptr : cut.data(), cut.size());
        CHECK(sane(s));
        // The cue block ends 64 bytes before EOF ("audio frames"); any cut inside it must fail.
        if (n < file.size() - 64) CHECK(!s.found);
    }
    CHECK(parseFlacCueSheet(file.data(), file.size()).found);
}

void TestEveryByteFlipIsSafe() {
    const auto file = sampleCueFile();
    for (size_t i = 0; i < file.size() - 64; ++i) {
        for (uint8_t mask : {uint8_t(0x01), uint8_t(0x80), uint8_t(0xff)}) {
            auto f = file;
            f[i] ^= mask;
            CHECK(sane(parseFlacCueSheet(f.data(), f.size())));
        }
    }
}

void TestId3SizePastEofAndFooterFlag() {
    // ID3v2 size points far past EOF: no fLaC magic is reachable → not found, no crash.
    std::vector<uint8_t> past = {'I', 'D', '3', 4, 0, 0, 0x7f, 0x7f, 0x7f, 0x7f};
    past.insert(past.end(), 32, 0);
    CHECK(!parseFlacCueSheet(past.data(), past.size()).found);

    // Footer flag (0x10): the tag is 10 header + size + 10 footer bytes.
    const auto body = sampleCueFile();
    std::vector<uint8_t> f = {'I', 'D', '3', 4, 0, 0x10, 0, 0, 0, 6};
    f.insert(f.end(), 6, 0);                                     // tag payload
    const char footer[] = {'3', 'D', 'I', 4, 0, 0x10, 0, 0, 0, 6};
    f.insert(f.end(), footer, footer + 10);
    f.insert(f.end(), body.begin(), body.end());
    const auto s = parseFlacCueSheet(f.data(), f.size());
    CHECK(s.found);
    CHECK(cueChildTimings(s).size() == 2);
}

void TestZeroLengthAndDuplicateCueBlocks() {
    // A zero-length CUESHEET block is malformed and skipped; the later valid block is used.
    const auto good = cueBlock(false, {{1, 0, true, {{1, 0}}}, {2, 48000 * 4, true, {{1, 0}}}});
    const auto other = cueBlock(false, {{1, 0, true, {{1, 0}}}, {2, 48000 * 7, true, {{1, 0}}}});
    const auto zero = flacFile({{0, streamInfo(48000, 48000 * 10)}, {5, {}}, {5, good}});
    const auto s0 = parseFlacCueSheet(zero.data(), zero.size());
    CHECK(s0.found);
    CHECK(cueChildTimings(s0).size() == 2 && cueChildTimings(s0)[1].startMs == 4000);

    // Two valid CUESHEET blocks: the first wins.
    const auto two = flacFile({{0, streamInfo(48000, 48000 * 10)}, {5, good}, {5, other}});
    const auto s2 = parseFlacCueSheet(two.data(), two.size());
    CHECK(s2.found);
    CHECK(cueChildTimings(s2)[1].startMs == 4000);
}

void TestTrackWithoutIndicesStartsAtTrackOffset() {
    const auto cue = cueBlock(false, {{1, 0, true, {{1, 0}}}, {2, 44100 * 9, true, {}}});
    const auto f = flacFile({{0, streamInfo(44100, 44100 * 20)}, {5, cue}});
    const auto kids = cueChildTimings(parseFlacCueSheet(f.data(), f.size()));
    CHECK(kids.size() == 2);
    CHECK(kids[1].startMs == 9000);
}

void TestMissingOrShortStreamInfoGivesNoTimings() {
    const auto cue = cueBlock(false, {{1, 0, true, {{1, 0}}}});
    // No STREAMINFO at all.
    const auto none = flacFile({{5, cue}});
    const auto s1 = parseFlacCueSheet(none.data(), none.size());
    CHECK(s1.found);
    CHECK(cueChildTimings(s1).empty());
    // STREAMINFO shorter than 18 bytes is ignored (no sample rate).
    const auto shortSi = flacFile({{0, std::vector<uint8_t>(10, 0xff)}, {5, cue}});
    CHECK(cueChildTimings(parseFlacCueSheet(shortSi.data(), shortSi.size())).empty());
}

void TestCorruptTrackEntriesAreDropped() {
    const auto cue = cueBlock(false, {
        {1, 0, true, {{1, 0}}},
        {1, 44100 * 3, true, {{1, 0}}},             // repeated number: first kept
        {2, 44100 * 5, true, {{1, 0}}},
        {3, 0xffffffffffffff00ULL, true, {{1, 0}}},  // absurd offset (would overflow ×1000)
        {4, 44100 * 50, true, {{1, 0}}},             // starts after the 10 s stream ends
        {5, 44100 * 6, true, {{1, 0xfffffffffff0ULL}}},  // absurd index offset
    });
    const auto f = flacFile({{0, streamInfo(44100, 44100 * 10)}, {5, cue}});
    const auto kids = cueChildTimings(parseFlacCueSheet(f.data(), f.size()));
    CHECK(kids.size() == 2);
    CHECK(kids[0].number == 1 && kids[0].startMs == 0);
    CHECK(kids[1].number == 2 && kids[1].startMs == 5000);

    // Unknown total length (0): only the overflow guard applies.
    const auto g = flacFile({{0, streamInfo(44100, 0)}, {5, cue}});
    CHECK(cueChildTimings(parseFlacCueSheet(g.data(), g.size())).size() == 3);
}

}  // namespace

int main() {
    TestEveryTruncationIsSafe();
    TestEveryByteFlipIsSafe();
    TestId3SizePastEofAndFooterFlag();
    TestZeroLengthAndDuplicateCueBlocks();
    TestTrackWithoutIndicesStartsAtTrackOffset();
    TestMissingOrShortStreamInfoGivesNoTimings();
    TestCorruptTrackEntriesAreDropped();
    TestTrackForgePopmMapping();
    TestWmpPopmMapping();
    TestPopmSelectionOrder();
    TestCdCueSheet();
    TestNonCdHiResSheetAndId3Prefix();
    TestNoCueSheetOrNotFlac();
    TestTruncatedAndCorruptBlocksAreRejected();
    TestSkipsLargeBlocksWithoutReadingThem();
    TestTimingsWithoutSampleRateAreEmpty();
    std::printf("tag logic checks: failures=%d\n", failures);
    return failures ? 1 : 0;
}
