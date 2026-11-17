package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the Privacy area (package M2-A4 split, BN-449).
 *
 * Owner: M2-D2 (privacy completion). Reveal private folders (session toggle, R19.13-01),
 * Reveal duration 5/15/60 min and Block screenshots.
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object PrivacyAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("privacy.revealPrivate", M2)
        put("privacy.revealDuration", M2)
        put("privacy.blockScreenshots", M2)
    }
}
