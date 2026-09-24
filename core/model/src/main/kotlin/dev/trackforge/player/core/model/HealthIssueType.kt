package dev.trackforge.player.core.model

/**
 * §5 Library Health buckets. Missing files and songs with no art are NOT issue rows —
 * they derive from `songs.missing` and `songs.artSource = 'none'` so they cannot disagree
 * with the scanner. Stored as strings, so appending values is free.
 */
enum class HealthIssueType {
    ORPHAN_INSTRUMENTAL,
    ORPHAN_STEM_SET,
    UNMATCHED_STEM_FILE,
    DUPLICATE_MAIN,
    BROKEN_CUE,
    DECODE_FAILURE,
}
