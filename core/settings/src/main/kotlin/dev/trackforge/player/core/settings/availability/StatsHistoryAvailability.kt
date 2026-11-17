package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the StatsHistory area (package M2-A4 split, BN-449).
 *
 * Owner: M2-B3 (stats capture) and M2-C4 (playlists: Recently played, Clear history). Clear
 * history (R19.11-04) moves `history.clearedBefore`; C4 wires the action and flips it here.
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object StatsHistoryAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("stats.clearHistory", M2)
    }
}
