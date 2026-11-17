package dev.trackforge.player.core.settings

import dev.trackforge.player.core.settings.availability.ArtAvailability
import dev.trackforge.player.core.settings.availability.AutoWidgetsAvailability
import dev.trackforge.player.core.settings.availability.DevicesAvailability
import dev.trackforge.player.core.settings.availability.LibraryUiAvailability
import dev.trackforge.player.core.settings.availability.LyricsAvailability
import dev.trackforge.player.core.settings.availability.PrivacyAvailability
import dev.trackforge.player.core.settings.availability.SearchAvailability
import dev.trackforge.player.core.settings.availability.StatsHistoryAvailability
import dev.trackforge.player.core.settings.availability.TagsAvailability
import dev.trackforge.player.core.settings.availability.VariantsAvailability

/**
 * §19 [R19-03] availability of registry keys that do not have a consumer yet (BN-027).
 *
 * Every key not listed here is [SettingAvailability.Available] and must have a consumer;
 * `SettingsRegistryTest` scans the production sources and fails when an available key is
 * referenced nowhere but the registry. When a consumer ships, delete its key from the map.
 *
 * M2 keys live in per-area files under `availability/` (BN-449), one per owning M2 package, so
 * each package flips only its own file ([areas]). This object keeps the M3, M4 and deferred
 * rows and aggregates the areas. A key may be listed once only (`SettingsRegistryTest`).
 *
 * Milestones follow plan §3: M1 engine & foundation, M2 library experience, M3 musician suite,
 * M4 identity & delight; DEFERRED = post-M4 backlog (§22).
 */
internal object SettingsAvailability {
    private val M3 = SettingAvailability.Planned("M3")
    private val M4 = SettingAvailability.Planned("M4")
    private val DEFERRED = SettingAvailability.Deferred

    /** The M2 area files, by area name. */
    val areas: Map<String, Map<String, SettingAvailability>> = linkedMapOf(
        "Search" to SearchAvailability.overrides,
        "LibraryUi" to LibraryUiAvailability.overrides,
        "Variants" to VariantsAvailability.overrides,
        "Art" to ArtAvailability.overrides,
        "Lyrics" to LyricsAvailability.overrides,
        "Tags" to TagsAvailability.overrides,
        "StatsHistory" to StatsHistoryAvailability.overrides,
        "Privacy" to PrivacyAvailability.overrides,
        "Devices" to DevicesAvailability.overrides,
        "AutoWidgets" to AutoWidgetsAvailability.overrides,
    )

    /** M3, M4 and deferred rows (not part of any M2 area). */
    val later: Map<String, SettingAvailability> = buildMap {
        // 19.2 Variants & Stems
        put("variants.stemRegistry", M3)
        put("variants.unknownStemAppearance", M3)
        put("variants.faderOrder", M3)
        put("variants.soloMode", M3)
        // §19.2 [R19.2-02] manual offset nudge moves to M3 pending the owner decision (BN-447).
        put(SettingsKeys.VARIANT_OFFSET_NUDGE_MS, M3)
        // 19.6 Practice
        put("practice.tempoFineStep", M3)
        put("practice.metronomeSound", M3)
        put("practice.metronomeFlash", M3)
        // 19.8 Interface
        put("ui.ambientVisualizer", M4)
        put("ui.keepScreenOnPractice", M3)
        // 19.9 Visualizer
        put("viz.presetBrowser", M4)
        put("viz.ambientOpacity", M4)
        put("viz.autoCycle", M4)
        put("viz.autoCycleIntervalSec", M4)
        put("viz.beatTransitions", M4)
        put("viz.presetEditor", M4)
        put("viz.fpsCap", M4)
        put("viz.resolutionScale", M4)
        put("viz.batterySaver", M4)
        put("viz.thermalFallback", M4)
        put("viz.importPreset", M4)
        put("viz.exportPreset", M4)
        // 19.11 Stats (dashboards, milestones and scrobbling are M4)
        put("stats.scrobbleEligibilityInfo", M4)
        put("stats.milestoneNotifications", M4)
        put("stats.recapCards", M4)
        put("stats.export", M4)
        put("stats.reset", M4)
        put("stats.nowPlayingBroadcast", M4)
        put("stats.scrobbleVariants", M4)
        put("stats.listenBrainzToken", M4)
        put("stats.lastfmKey", M4)
        put("stats.lastfmSecret", M4)
        put("stats.lastfmConnect", M4)
        // 19.14 Backup
        put("backup.folder", M4)
        put("backup.components", M4)
        put("backup.schedule", M4)
        put("backup.versionsKept", M4)
        put("backup.now", M4)
        put("backup.restore", M4)
        // 19.15 Advanced
        put("advanced.midi", DEFERRED)
        // 19.16 About & licenses: both rows open LicensesScreen (BN-195), so they are available.
    }

    val overrides: Map<String, SettingAvailability> = buildMap {
        putAll(later)
        for (area in areas.values) putAll(area)
    }
}
