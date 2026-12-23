package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the Variants area (package M2-A4 split, BN-451).
 *
 * Owner: M2-B2 (matching, stem packs) and M2-C2 (variant modes, pill, indicator). §19.2 rows
 * that arrive in M2 and the Now Playing variant pill (§19.8).
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object VariantsAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("variants.startupMode", M2)
        put("variants.indicator", M2)
        put("variants.detectStemPacks", M2)
        put("ui.npVariantPill", M2)
    }
}
