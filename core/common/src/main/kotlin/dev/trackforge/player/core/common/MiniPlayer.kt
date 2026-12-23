package dev.trackforge.player.core.common

/**
 * §18.6 mini-player + §10 variant badge truth table.
 *
 * Badge [R10-11]: Main → none; Instrumental → `INST`; Stems flat → none; Stems altered → `STEMS`;
 * any mode whose selected variant is missing and fell back to Main → hollow dot on the pill.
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
     * One row of the §10 indicator truth table [R10-11], with the descriptions [R10-14] requires
     * so that no state is conveyed by colour or shape alone.
     *
     * @property badge `INST`, `STEMS` or null.
     * @property fallbackDot hollow dot on the variant pill: the selected variant is missing and
     *   Main is playing instead.
     * @property contentDescription what the indicator is, null when nothing is shown.
     * @property stateDescription the playback mode in words; always set.
     */
    data class Indicator(
        val badge: String?,
        val fallbackDot: Boolean,
        val contentDescription: String?,
        val stateDescription: String,
    )

    /**
     * [selectedMode] is the [dev.trackforge.player.core.model.VariantMode] name the user chose.
     * [fellBackToMain] is true when that variant is missing for the current song and Main plays:
     * no `INST`/`STEMS` badge then (Main is what is heard), only the hollow dot.
     */
    fun indicator(selectedMode: String, stemsAltered: Boolean, fellBackToMain: Boolean = false): Indicator {
        if (fellBackToMain && selectedMode != "MAIN") {
            val wanted = if (selectedMode == "INST") "Instrumental" else "Stems"
            return Indicator(
                badge = null,
                fallbackDot = true,
                contentDescription = "$wanted unavailable",
                stateDescription = "$wanted unavailable, playing Main",
            )
        }
        return when (badge(selectedMode, stemsAltered)) {
            "INST" -> Indicator("INST", false, "Instrumental", "Playing instrumental")
            "STEMS" -> Indicator("STEMS", false, "Stems mix", "Playing stems, mix altered")
            else -> Indicator(
                badge = null,
                fallbackDot = false,
                contentDescription = null,
                stateDescription = if (selectedMode == "STEMS") "Playing stems, flat mix" else "Playing Main",
            )
        }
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
