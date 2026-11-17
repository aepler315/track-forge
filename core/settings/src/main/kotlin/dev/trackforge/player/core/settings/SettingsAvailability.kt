package dev.trackforge.player.core.settings

/**
 * §19 [R19-03] availability of registry keys that do not have a consumer yet (BN-027).
 *
 * Every key not listed here is [SettingAvailability.Available] and must have a consumer;
 * `SettingsRegistryTest` scans the production sources and fails when an available key is
 * referenced nowhere but the registry. When a consumer ships, delete its key from this map.
 *
 * Milestones follow plan §3: M1 engine & foundation, M2 library experience, M3 musician suite,
 * M4 identity & delight; DEFERRED = post-M4 backlog (§22).
 */
internal object SettingsAvailability {
    private val M1 = SettingAvailability.Planned("M1")
    private val M2 = SettingAvailability.Planned("M2")
    private val M3 = SettingAvailability.Planned("M3")
    private val M4 = SettingAvailability.Planned("M4")
    private val DEFERRED = SettingAvailability.Deferred

    val overrides: Map<String, SettingAvailability> = buildMap {
        // 19.1 Library
        put("library.runSetup", M1) // §18.0 Setup flow not built
        put("library.quickRescan", M1) // FolderScanner always does a full walk (BN-009)
        put("library.cueSourcePrecedence", M1)
        put("library.compilationDisplay", M2)
        // 19.2 Variants & Stems
        put("variants.startupMode", M2)
        put("variants.indicator", M2)
        put("variants.stemRegistry", M3)
        put("variants.unknownStemAppearance", M3)
        put("variants.faderOrder", M3)
        put("variants.soloMode", M3)
        // 19.3 Playback & Queue
        put("playback.tapAction", M1)
        put("playback.playNextInsertion", M1) // BN-019
        put("playback.repeat", M1)
        // 19.4 Audio Engine (no engine consumer for these stream options yet)
        put("audio.aaudioPerfMode", M1)
        put("audio.resamplerQuality", M1)
        put("audio.bufferSize", M1)
        // 19.5 EQ & Reverb
        put("eq.spectrumOverlay", M1)
        // 19.6 Practice
        put("practice.tempoFineStep", M3)
        put("practice.metronomeSound", M3)
        put("practice.metronomeFlash", M3)
        // 19.7 Search
        put("search.typoTolerance", M2)
        put("search.diacriticFolding", M2)
        put("search.indexFilenames", M2)
        put("search.recentSearches", M2)
        put("search.clearRecent", M2)
        put("search.liveAsYouType", M2)
        // 19.8 Interface
        put("ui.theme", M1)
        put("ui.amoled", M1)
        put("ui.dynamicColor", M1)
        put("ui.accentFromArt", M2)
        put("ui.density", M2)
        put("ui.gridColumns", M2)
        put("ui.fastScroll", M2)
        put("ui.formatBadges", M2)
        put("ui.npVariantPill", M2)
        put("ui.npSecondaryRow", M1)
        put("ui.npQueuePeek", M1)
        put("ui.ambientVisualizer", M4)
        put("ui.gestureArtSwipe", M1)
        put("ui.gestureDoubleTap", M1)
        put("ui.gestureLongPressMenu", M1)
        put("ui.haptics", M1)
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
        // 19.10 Metadata, Lyrics & Online
        put("meta.discogsToken", M2)
        put("meta.musixmatchKey", M2)
        put("meta.legacyTextEncoding", M2)
        put("meta.tagWriteFormat", M2)
        put("meta.ratingWriteBack", M2)
        put("meta.artWriteMode", M2)
        // 19.11 Stats
        put("stats.milestoneNotifications", M4)
        put("stats.recapCards", M4)
        put("stats.export", M4)
        put("stats.reset", M4)
        put("stats.nowPlayingBroadcast", M4)
        put("stats.listenBrainzToken", M4)
        put("stats.lastfmKey", M4)
        put("stats.lastfmSecret", M4)
        put("stats.lastfmConnect", M4)
        // 19.13 Privacy
        put("privacy.revealDuration", M2)
        // 19.14 Backup
        put("backup.folder", M4)
        put("backup.components", M4)
        put("backup.schedule", M4)
        put("backup.versionsKept", M4)
        put("backup.now", M4)
        put("backup.restore", M4)
        // 19.15 Advanced
        put("advanced.rebuildSearchIndex", M2)
        put("advanced.vacuumDb", M1)
        put("advanced.clearArtCache", M2)
        put("advanced.logging", M1)
        put("advanced.exportLogs", M1)
        put("advanced.experimental", M1)
        put("advanced.batteryOptimization", M1)
        put("advanced.midi", DEFERRED)
        // 19.16 About & licenses (BN-015)
        put("about.ffmpegNotice", M1)
        put("about.licenses", M1)
    }
}
