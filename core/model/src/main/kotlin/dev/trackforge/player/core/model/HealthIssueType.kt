package dev.trackforge.player.core.model

/**
 * §5 Library Health buckets. Missing files are NOT an issue row — they're derived from
 * songs.missing so the two can never disagree. Stored as strings, so appending values is free.
 */
enum class HealthIssueType {
    ORPHAN_INSTRUMENTAL,
    ORPHAN_STEM_SET,
    DUPLICATE_MAIN,

    // Reserved for later scanner stages (§5): not written yet.
    UNMATCHED_STEM_FILE,
    BROKEN_CUE,
    DECODE_FAILURE,
}
