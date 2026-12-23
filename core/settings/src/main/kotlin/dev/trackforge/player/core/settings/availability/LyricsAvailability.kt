package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the Lyrics area (package M2-A4 split, BN-451).
 *
 * Owner: M2-B4 (lyrics). Musixmatch secret (R15-03, value in the SecretStore) and Legacy text
 * encoding (R19.10-07).
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object LyricsAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("meta.musixmatchKey", M2)
        put("meta.legacyTextEncoding", M2)
    }
}
