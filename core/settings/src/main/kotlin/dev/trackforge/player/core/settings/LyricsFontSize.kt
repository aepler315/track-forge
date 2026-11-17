package dev.trackforge.player.core.settings

/**
 * §19.10 Lyrics font size: an integer slider in sp (BN-032). Legacy dropdown values
 * `s`/`m`/`l`/`xl` map to 14/16/20/24 sp so stored choices survive the type change.
 */
object LyricsFontSize {
    const val MIN_SP = 12
    const val MAX_SP = 32
    const val STEP_SP = 2
    const val DEFAULT_SP = 16

    val LEGACY_VALUES: Map<String, String> = mapOf(
        "s" to "14",
        "m" to "16",
        "l" to "20",
        "xl" to "24",
    )

    /** Parses a stored value (legacy letters included) into a clamped sp size. */
    fun parseSp(raw: String): Int {
        val value = LEGACY_VALUES[raw.trim().lowercase()] ?: raw.trim()
        return value.toIntOrNull()?.coerceIn(MIN_SP, MAX_SP) ?: DEFAULT_SP
    }
}
