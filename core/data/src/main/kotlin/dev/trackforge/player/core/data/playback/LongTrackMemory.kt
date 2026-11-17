package dev.trackforge.player.core.data.playback

/**
 * §9 long-track position memory: songs whose playable duration exceeds the threshold (R9-13, strict) resume from the last
 * stored position. Near-end (default 95%) is treated as finished so the next play starts at 0.
 */
object LongTrackMemory {
    const val DEFAULT_THRESHOLD_MIN = 10
    const val FINISHED_PERCENT = 95

    fun applies(durationMs: Long, thresholdMs: Long, enabled: Boolean): Boolean =
        enabled && thresholdMs > 0L && durationMs > thresholdMs

    /** Start position to use when the caller asked for 0; null means stay at 0. */
    fun resumePositionMs(
        durationMs: Long,
        lastPositionMs: Long,
        thresholdMs: Long,
        enabled: Boolean,
    ): Long? {
        if (!applies(durationMs, thresholdMs, enabled)) return null
        if (lastPositionMs <= 0L) return null
        if (isFinished(durationMs, lastPositionMs)) return null
        return if (durationMs > 0L) lastPositionMs.coerceAtMost(durationMs) else lastPositionMs
    }

    /** Value to persist, or null if this track is not long enough to remember. */
    fun storePositionMs(
        durationMs: Long,
        positionMs: Long,
        thresholdMs: Long,
        enabled: Boolean,
    ): Long? {
        if (!applies(durationMs, thresholdMs, enabled)) return null
        if (isFinished(durationMs, positionMs)) return 0L
        return positionMs.coerceAtLeast(0L)
    }

    private fun isFinished(durationMs: Long, positionMs: Long): Boolean =
        durationMs > 0L && positionMs * 100 >= durationMs * FINISHED_PERCENT
}
