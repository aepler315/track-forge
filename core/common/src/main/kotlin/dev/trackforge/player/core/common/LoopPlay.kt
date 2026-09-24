package dev.trackforge.player.core.common

/**
 * Finite A-B loop play count (§4 / §8.7 / §11).
 *
 * [INFINITE] (0) wraps forever. A positive N plays the region N times
 * (wrap while completed plays &lt; N), then the loop deactivates and
 * playback continues.
 */
object LoopPlay {

    const val INFINITE = 0

    /** Matches Settings §19.6 `practice.defaultLoopCount` options. */
    val COUNT_OPTIONS: List<Int> = listOf(INFINITE, 2, 4, 8, 16)

    val COLORS: List<Int> = listOf(
        0xFF3F51B5.toInt(),
        0xFFE53935.toInt(),
        0xFFFB8C00.toInt(),
        0xFFFDD835.toInt(),
        0xFF43A047.toInt(),
        0xFF1E88E5.toInt(),
        0xFF8E24AA.toInt(),
        0xFF6D4C41.toInt(),
    )

    val DEFAULT_COLOR: Int = COLORS.first()

    fun parseCount(raw: String): Int {
        val t = raw.trim().lowercase()
        if (t.isEmpty() || t == "inf" || t == "∞") return INFINITE
        return t.toIntOrNull()?.coerceAtLeast(0) ?: INFINITE
    }

    fun label(playCount: Int): String = if (playCount <= INFINITE) "∞" else playCount.toString()

    /**
     * After a completed A→B pass ([completedPlays] is 1-based), wrap back
     * to A iff the loop still has remaining plays.
     */
    fun shouldWrap(playCount: Int, completedPlays: Int): Boolean {
        if (playCount <= INFINITE) return true
        return completedPlays < playCount
    }
}
