package dev.trackforge.player.core.settings

/**
 * §18.8 [R18.8-01] / §19.8 theme selection (BN-265): System / Light / Dark, an AMOLED true-black
 * variant that applies to dark only, and Material You dynamic color (API 31+, on by default).
 * Pure so the scheme choice is unit-tested; the app's Compose theme renders a [ThemeSpec].
 */
data class ThemeSpec(
    val dark: Boolean,
    /** True-black surfaces; only ever set together with [dark]. */
    val amoled: Boolean,
    /** Wallpaper-derived scheme; only when the platform supports it. */
    val dynamic: Boolean,
)

object ThemeSettings {
    /** First API level with Material You dynamic color. */
    const val DYNAMIC_COLOR_MIN_SDK = 31

    fun resolve(
        theme: String,
        amoled: String,
        dynamicColor: String,
        systemDark: Boolean,
        sdkInt: Int,
    ): ThemeSpec {
        val dark = when (theme) {
            "light" -> false
            "dark" -> true
            else -> systemDark
        }
        return ThemeSpec(
            dark = dark,
            amoled = dark && amoled == "true",
            dynamic = dynamicColor != "false" && sdkInt >= DYNAMIC_COLOR_MIN_SDK,
        )
    }
}
