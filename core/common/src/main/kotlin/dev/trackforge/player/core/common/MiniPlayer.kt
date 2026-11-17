package dev.trackforge.player.core.common

/**
 * §18.6 mini-player + §10 variant indicator truth table ([R10-11], [R10-14]).
 *
 * Badge: Main → none; Instrumental → `INST`; Stems flat → none; Stems altered → `STEMS`;
 * any mode whose selected variant is missing (fell back to Main) → no badge, hollow dot on the
 * pill. [indicator] returns the whole row including content and state descriptions; [badge] is
 * the M1 text-only form. Tested row by row in `MiniPlayerTest` ([R21.3-47]). BN-438.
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
     * §10 [R10-11] "flat" for Stems: every fader at 0 dB, no mute or solo, master at 0 dB, and no
     * active-profile rule matched a present stem (R10-12). Anything else is a deviation.
     */
    fun stemsDeviate(
        faderDbs: Collection<Float>,
        anyMuteOrSolo: Boolean,
        masterDb: Float,
        profileRuleApplied: Boolean,
    ): Boolean = anyMuteOrSolo || profileRuleApplied || masterDb != 0f || faderDbs.any { it != 0f }

    /**
     * One §10 indicator row. [badge] is the visible text or null; [hollowDot] marks the
     * fallback-to-Main state on the pill. [contentDescription] names what the badge or dot is and
     * [stateDescription] the state it conveys ([R10-14]: no state by colour alone); both are null
     * when nothing is shown. The badge is UI-only and never goes into MediaSession metadata (R10-13).
     */
    data class VariantIndicator(
        val badge: String?,
        val hollowDot: Boolean,
        val contentDescription: String?,
        val stateDescription: String?,
    ) {
        val visible: Boolean get() = badge != null || hollowDot
    }

    val INDICATOR_NONE = VariantIndicator(badge = null, hollowDot = false, contentDescription = null, stateDescription = null)

    /**
     * The §10 truth table. [variantMode] is the *selected* mode's name (MAIN, INST, STEMS);
     * [fellBackToMain] is true when that mode's variant is missing and Main plays instead
     * (§10 R10-04); it takes precedence over the mode's own row. [stemsAltered] is the result of
     * [stemsDeviate].
     */
    fun indicator(variantMode: String, stemsAltered: Boolean, fellBackToMain: Boolean = false): VariantIndicator {
        if (fellBackToMain && variantMode != "MAIN") {
            val wanted = if (variantMode == "STEMS") "Stems" else "Instrumental"
            return VariantIndicator(
                badge = null,
                hollowDot = true,
                contentDescription = "$wanted unavailable",
                stateDescription = "$wanted missing, playing main version",
            )
        }
        return when (variantMode) {
            "INST" -> VariantIndicator(
                badge = "INST",
                hollowDot = false,
                contentDescription = "Instrumental",
                stateDescription = "Instrumental version playing",
            )
            "STEMS" -> if (stemsAltered) {
                VariantIndicator(
                    badge = "STEMS",
                    hollowDot = false,
                    contentDescription = "Stems",
                    stateDescription = "Stem mix changed from flat",
                )
            } else {
                INDICATOR_NONE
            }
            else -> INDICATOR_NONE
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
