package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the Tags area (package M2-A4 split, BN-449).
 *
 * Owner: M2-D1 (tag editor and providers). Discogs secret (R15-05, value in the SecretStore),
 * tag write format, rating write-back and art write mode.
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object TagsAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("meta.discogsToken", M2)
        put("meta.tagWriteFormat", M2)
        put("meta.ratingWriteBack", M2)
        put("meta.artWriteMode", M2)
    }
}
