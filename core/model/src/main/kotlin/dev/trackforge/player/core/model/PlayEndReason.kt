package dev.trackforge.player.core.model

/**
 * §4 `play_events.endReason` / §14 [R14-09]. Null on a row means "still open" for new rows, or a
 * legacy (pre-v11) row; consumers derive the legacy value with [PlayEvent.effectiveEndReason].
 */
enum class PlayEndReason {
    NATURAL,
    SKIP,
    STOP,
}
