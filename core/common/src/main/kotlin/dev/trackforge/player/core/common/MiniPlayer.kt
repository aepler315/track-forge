package dev.trackforge.player.core.common

/**
 * §18.6 mini-player + §10 variant badge truth table.
 *
 * Badge: Main → none; Instrumental → `INST`; Stems flat → none; Stems altered → `STEMS`.
 */
object MiniPlayer {

    const val ROUTE_NOW_PLAYING = "nowplaying"

    enum class Swipe {
        Expand,
        Stop,
        Ignore,
    }

    fun visible(hasCurrentSong: Boolean, route: String?): Boolean =
        hasCurrentSong && route != ROUTE_NOW_PLAYING

    fun progress(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /** [variantMode] is [dev.trackforge.player.core.model.VariantMode] name. */
    fun badge(variantMode: String, stemsAltered: Boolean): String? = when (variantMode) {
        "INST" -> "INST"
        "STEMS" -> if (stemsAltered) "STEMS" else null
        else -> null
    }

    /**
     * Tap or swipe-up expands Now Playing. Horizontal swipe-away stops.
     * Swipe-down is ignored (the bar is already collapsed).
     */
    fun swipe(dx: Float, dy: Float, slopPx: Float = 24f): Swipe {
        val ax = kotlin.math.abs(dx)
        val ay = kotlin.math.abs(dy)
        if (ax < slopPx && ay < slopPx) return Swipe.Expand
        return if (ay >= ax) {
            if (dy < 0f) Swipe.Expand else Swipe.Ignore
        } else {
            Swipe.Stop
        }
    }
}
