package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the AutoWidgets area (package M2-A4 split, BN-451).
 *
 * Owner: M2-D3 (Android Auto, widgets, shortcuts). No §19 row of this area is planned at the
 * start of M2: Android Auto, its tabs and Widget options are already available. D3 adds an
 * entry here only if a row must be held back.
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package named above edits this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object AutoWidgetsAvailability {
    val overrides: Map<String, SettingAvailability> = buildMap {
        // (none at the start of M2)
    }
}
