// TagLib-independent tag logic for the scan-time tag reader (§5, §15). Kept free of TagLib and
// JNI so the native host ctest covers it (engine/audio/src/test/cpp/tag_logic_tests.cpp).
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace trackforge::tags {

// ---------------------------------------------------------------------------------------------
// §15 R15-25 POPM rating selection and mapping.
// ---------------------------------------------------------------------------------------------

/** POPM email TrackForge writes and reads first (BN-098: §15 leaves the mailbox unspecified). */
inline constexpr const char* kTrackForgePopmEmail = "TrackForge";
/** Windows Media Player's POPM email — the second-preference frame. */
inline constexpr const char* kWmpPopmEmail = "Windows Media Player 9 Series";

struct PopmFrame {
    std::string email;
    int rating = 0;  // raw byte 0..255
};

/** TrackForge frame (read): 0 → 0, else round(byte × 10 / 255), at least 1. */
int mapTrackForgePopm(int byte);

/** WMP frame and any other email (read): 1–31/32–95/96–159/160–223/224–255 → 2/4/6/8/10. */
int mapWmpPopm(int byte);

/**
 * TrackForge email frame first, then WMP, then the highest mapped rating of the rest.
 * Returns −1 when there is no POPM frame at all (rating absent; the caller decides).
 */
int selectPopmRating(const std::vector<PopmFrame>& frames);

// ---------------------------------------------------------------------------------------------
// FLAC CUESHEET metadata block (type 5) — TagLib does not expose it (§5 R5-34 embedded cue).
// ---------------------------------------------------------------------------------------------

struct FlacCueIndex {
    int number = 0;
    uint64_t offsetSamples = 0;  // relative to the track offset
};

struct FlacCueTrack {
    int number = 0;               // 1..99 audio tracks; 170 (CD) / 255 (non-CD) = lead-out
    uint64_t offsetSamples = 0;   // track offset from the start of the stream
    bool isAudio = true;
    std::vector<FlacCueIndex> indices;
};

struct FlacCueSheet {
    bool found = false;
    bool isCd = false;
    uint32_t sampleRate = 0;      // from STREAMINFO
    uint64_t totalSamples = 0;    // from STREAMINFO (0 = unknown)
    std::vector<FlacCueTrack> tracks;  // as stored, lead-out included
};

/** One playable cue child derived from the block: start of INDEX 01 (else the first index). */
struct CueChildTiming {
    int number = 0;
    int64_t startMs = 0;
};

/**
 * Random-access reader: fill [len] bytes at absolute [offset]; false on short read / error.
 * Lets the parser skip large PICTURE blocks without reading them.
 */
using ReadAt = std::function<bool(uint64_t offset, uint8_t* dst, size_t len)>;

/**
 * Walks the FLAC metadata blocks (skipping a leading ID3v2 tag) and parses STREAMINFO plus the
 * first CUESHEET block. Returns found = false when the stream is not FLAC, has no CUESHEET, or
 * the block is malformed (bounds-checked; never reads past a block).
 */
FlacCueSheet parseFlacCueSheet(const ReadAt& read);

/** Same, over an in-memory buffer (host tests, small files). */
FlacCueSheet parseFlacCueSheet(const uint8_t* data, size_t size);

/**
 * Audio tracks (lead-out and data tracks dropped) with start times in ms, sorted by start.
 * Empty when the sheet has no sample rate or no audio track. Corrupt entries are dropped: a
 * repeated TRACK number (first kept), an offset beyond FLAC's 36-bit sample range, or a start
 * at/after the end of a stream whose total length STREAMINFO declares.
 */
std::vector<CueChildTiming> cueChildTimings(const FlacCueSheet& sheet);

}  // namespace trackforge::tags
