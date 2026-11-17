package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the LibraryUi area (package M2-A4 split, BN-449).
 *
 * Owner: M2-C1 (library and search UI). §19.8 per-view density and grid columns, fast scroll
 * and format badges (§18.1, §18.10).
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object LibraryUiAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("ui.density", M2)
        put("ui.gridColumns", M2)
        put("ui.fastScroll", M2)
        put("ui.formatBadges", M2)
    }
}
