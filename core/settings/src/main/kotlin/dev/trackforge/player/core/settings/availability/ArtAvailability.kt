package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the Art area (package M2-A4 split, BN-451).
 *
 * Owner: M2-C3 (art pipeline). Accent from album art (§19.8, §18.8) and Clear art cache
 * (§19.15, R19.15-01).
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object ArtAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("ui.accentFromArt", M2)
        put("advanced.clearArtCache", M2)
    }
}
