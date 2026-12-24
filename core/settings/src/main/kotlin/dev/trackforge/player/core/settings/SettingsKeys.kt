package dev.trackforge.player.core.settings

/**
 * Keys that have live code consumers. Values MUST match [SettingsRegistry] declarations —
 * the registry is the single source of truth for defaults, titles, and types (§0).
 */
object SettingsKeys {
    const val INSTRUMENTAL_SUFFIXES = "library.instrumentalSuffixes"
    const val STEMS_SUFFIXES = "library.stemsSuffixes"
    const val LENIENT_IGNORE_LEADING_TRACK_NUMBERS = "library.lenientIgnoreLeadingTrackNumbers"
    const val RESPECT_NOMEDIA = "library.respectNoMedia"
    const val IGNORE_PATTERNS = "library.ignorePatterns"
    const val MINIMUM_DURATION_FILTER_ENABLED = "library.minimumDurationFilterEnabled"
    const val MINIMUM_DURATION_SECONDS = "library.minimumDurationSeconds"
    const val PREFER_CUE_SPLIT = "library.preferCueSplit"
    const val HIDE_CUE_SOURCE = "library.hideCueSource"

    // §14/§19.11 counting rule — a play counts at >=percent listened OR >=minutes, both editable.
    const val STATS_COUNT_THRESHOLD_PERCENT = "stats.countThresholdPercent"
    const val STATS_COUNT_THRESHOLD_MINUTES = "stats.countThresholdMinutes"

    /** Empty = no global profile. Numeric string = [dev.trackforge.player.core.model.StemProfile] id. */
    const val ACTIVE_STEM_PROFILE_ID = "variants.activeStemProfileId"
    const val ENTER_STEMS_STATE = "variants.enterStemsState"

    /** §19.4 stream options, applied through the engine's output config (§8.6, BN-263). */
    const val AAUDIO_PERF_MODE = "audio.aaudioPerfMode"
    const val BIT_DEPTH = "audio.bitDepth"
    const val BUFFER_SIZE = "audio.bufferSize"
    const val RESAMPLER_QUALITY = "audio.resamplerQuality"

    /** §19.8 / §18.8 theming (BN-265). */
    const val THEME = "ui.theme"
    const val AMOLED = "ui.amoled"
    const val DYNAMIC_COLOR = "ui.dynamicColor"

    /** §19.8 / §18.4 Now Playing rows and art gestures, §18.9 haptics (BN-265). */
    const val NP_SECONDARY_ROW = "ui.npSecondaryRow"
    const val NP_QUEUE_PEEK = "ui.npQueuePeek"
    const val GESTURE_ART_SWIPE = "ui.gestureArtSwipe"
    const val GESTURE_DOUBLE_TAP = "ui.gestureDoubleTap"
    const val GESTURE_LONG_PRESS_MENU = "ui.gestureLongPressMenu"
    const val HAPTICS = "ui.haptics"

    /** §19.15 Advanced (BN-266). */
    const val LOGGING = "advanced.logging"

    /** §18.0 [R18.0-01] internal: "true" once Setup was finished or skipped (BN-262). */
    const val SETUP_COMPLETED = "setup.completed"

    const val PRACTICE_MEMORY = "practice.memory"
    const val FORMANT_PRESERVE = "practice.formantPreserve"
    const val SPEED_TRAINER_DEFAULTS = "practice.speedTrainerDefaults"
    const val JUMP_BACK_SEC = "practice.jumpBackSec"
    const val COUNT_IN_BARS = "practice.countInBars"
    const val METRONOME_VOLUME = "practice.metronomeVolume"
    const val TAP_TEMPO_SAVES_BPM = "practice.tapTempoSavesBpm"
    const val WAVEFORM_GENERATION = "practice.waveformGeneration"
    const val WAVEFORM_CACHE_MB = "practice.waveformCacheMb"
    const val WAVEFORM_LR_SPLIT = "practice.waveformLrSplit"
    const val LIBRARY_TABS = "ui.libraryTabs"
    const val LOCK_SCREEN_ART = "ui.lockScreenArt"
    const val NOTIFICATION_SLOT_1 = "ui.notificationSlot1"
    const val NOTIFICATION_SLOT_2 = "ui.notificationSlot2"
    const val WIDGET_OPTIONS = "ui.widgetOptions"
    const val ANDROID_AUTO = "devices.androidAuto"
    const val ANDROID_AUTO_TABS = "devices.androidAutoTabs"
    const val PER_DEVICE_RULES = "devices.perDeviceRules"
    const val PAUSE_ON_DISCONNECT = "devices.pauseOnDisconnect"
    const val RECONNECT_GRACE_SEC = "devices.reconnectGraceSec"
    const val BUTTON_SINGLE = "devices.buttonSingle"
    const val BUTTON_DOUBLE = "devices.buttonDouble"
    const val BUTTON_TRIPLE = "devices.buttonTriple"
    const val BUTTON_LONG = "devices.buttonLong"
    const val TRANSIENT_FOCUS = "devices.transientFocus"
    const val DUCK_LEVEL_DB = "devices.duckLevelDb"
    const val RESUME_AFTER_INTERRUPTION = "devices.resumeAfterInterruption"
    const val RESUME_AFTER_CALL = "devices.resumeAfterCall"
    const val PRIVACY_REVEAL_METHOD = "privacy.revealMethod"
    const val PRIVACY_AUTO_HIDE_ON_SCREEN_OFF = "privacy.autoHideOnScreenOff"
    const val PRIVACY_INCOGNITO = "privacy.incognito"
    const val PRIVACY_AUTO_INCOGNITO_WHEN_REVEALED = "privacy.autoIncognitoWhenRevealed"
    const val PRIVACY_HIDE_IN_RECENTS = "privacy.hideInRecents"
    const val MUSICBRAINZ_ENABLED = "meta.musicBrainzEnabled"
    const val LRCLIB_ENABLED = "meta.lrclibEnabled"
    const val AUTO_FETCH_LYRICS = "meta.autoFetchLyrics"
    const val SAVE_LRC_SIDECAR = "meta.saveLrcSidecar"
    const val LYRICS_FONT_SIZE = "meta.lyricsFontSize"
    const val SYNCED_HIGHLIGHT = "meta.syncedHighlight"
    const val TAP_LINE_TO_SEEK = "meta.tapLineToSeek"
    const val NP_LYRICS_BUTTON = "ui.npLyricsButton"
    const val NP_TECH_READOUT = "ui.npTechReadout"
    const val NP_RATING = "ui.npRating"
    const val NP_FAVORITE = "ui.npFavorite"
    const val SEEKBAR_STYLE = "ui.seekbarStyle"
    const val GESTURE_FINE_SCRUB = "ui.gestureFineScrub"
    const val LOOP_NUDGE_STEP = "practice.loopNudgeStep"
    const val DEFAULT_LOOP_COUNT = "practice.defaultLoopCount"
    const val TAP_ACTION = "playback.tapAction"
    const val PLAY_NEXT_INSERTION = "playback.playNextInsertion"
    const val REPEAT = "playback.repeat"
    const val SHUFFLE_MODE = "playback.shuffleMode"
    const val ANTI_REPEAT_WINDOW = "playback.antiRepeatWindow"
    const val RESHUFFLE_ON_WRAP = "playback.reshuffleOnWrap"
    const val AUTO_CONTINUE = "playback.autoContinue"
    const val RESUME_ON_LAUNCH = "playback.resumeOnLaunch"
    const val PERSISTENT_QUEUE = "playback.persistentQueue"
    const val LONG_TRACK_MEMORY = "playback.longTrackMemory"
    const val LONG_TRACK_THRESHOLD_MIN = "playback.longTrackThresholdMin"
    const val SCAN_ON_LAUNCH = "library.scanOnLaunch"
    const val WATCH_FOR_CHANGES = "library.watchForChanges"
    const val VARIANT_MAPPING = "library.variantMapping"
    const val MISSING_VARIANT_BEHAVIOR = "variants.missingBehavior"
    const val SLEEP_TIMER_DEFAULTS = "playback.sleepTimerDefaults"

    // --- M2 inventory (package M2-A4, R19-01). Later M2 packages read these constants and flip
    // only their own `availability/<Area>Availability.kt`; they do not edit this file. ---------

    /** §19.1 / §5 [R5-44]: default for folders whose compilation mode is Default (null). */
    const val COMPILATION_DISPLAY = "library.compilationDisplay"

    /** §19.8 [R19.8-03]: toggling recomputes the stored sort-key columns in a background job. */
    const val IGNORE_ARTICLES = "library.ignoreArticles"

    /** §19.2 / §6 [R6-09]. */
    const val DETECT_STEM_PACKS = "variants.detectStemPacks"
    const val STARTUP_VARIANT_MODE = "variants.startupMode"
    const val VARIANT_INDICATOR = "variants.indicator"

    /** §19.2 [R19.2-02] per-item offset nudge range (ms), PLANNED(M3) pending the owner decision (BN-449). */
    const val VARIANT_OFFSET_NUDGE_MS = "variants.offsetNudgeMs"

    /** §19.7 search toggles: query-time only, never a reindex ([R19.7-01]). */
    const val SEARCH_TYPO_TOLERANCE = "search.typoTolerance"
    const val SEARCH_DIACRITIC_FOLDING = "search.diacriticFolding"
    const val SEARCH_INDEX_FILENAMES = "search.indexFilenames"
    const val SEARCH_RECENT_ENABLED = "search.recentSearches"
    const val SEARCH_CLEAR_RECENT = "search.clearRecent"
    const val SEARCH_LIVE_AS_YOU_TYPE = "search.liveAsYouType"

    /** §7 [R7-20] internal: typed versioned JSON list, see [RecentSearches]. */
    const val RECENT_SEARCH_QUERIES = "search.recentQueries"

    /** §19.8 Interface rows that arrive in M2. */
    const val ACCENT_FROM_ART = "ui.accentFromArt"
    const val DENSITY = "ui.density"
    const val GRID_COLUMNS = "ui.gridColumns"
    const val FAST_SCROLL = "ui.fastScroll"
    const val FORMAT_BADGES = "ui.formatBadges"
    const val NP_VARIANT_PILL = "ui.npVariantPill"

    /** §19.10 secrets ([R19.10-01], [R15-05]): values live in the SecretStore, never in settings. */
    const val DISCOGS_TOKEN = "meta.discogsToken"
    const val MUSIXMATCH_KEY = "meta.musixmatchKey"

    /**
     * Plex sign-in (BN-460): SecretStore only. Not a registry row, because the user never types
     * it; see [SettingsRegistry.internalSecrets].
     */
    const val PLEX_SESSION = "plex.session"
    const val LEGACY_TEXT_ENCODING = "meta.legacyTextEncoding"
    const val TAG_WRITE_FORMAT = "meta.tagWriteFormat"
    const val RATING_WRITE_BACK = "meta.ratingWriteBack"
    const val ART_WRITE_MODE = "meta.artWriteMode"

    /** §19.11 Clear history action and its internal watermark ([R4-10], [R19.11-04]). */
    const val CLEAR_HISTORY = "stats.clearHistory"
    const val HISTORY_CLEARED_BEFORE = "history.clearedBefore"

    /** §4 daily_stats rollup watermark ([R14-11]), internal. */
    const val STATS_ROLLUP_WATERMARK = "stats.rollupWatermark"

    /** §19.13 privacy rows that arrive in M2. */
    const val PRIVACY_REVEAL_PRIVATE = "privacy.revealPrivate"
    const val PRIVACY_REVEAL_DURATION = "privacy.revealDuration"
    const val PRIVACY_BLOCK_SCREENSHOTS = "privacy.blockScreenshots"

    /** §19.15 actions that arrive in M2. */
    const val REBUILD_SEARCH_INDEX = "advanced.rebuildSearchIndex"
    const val CLEAR_ART_CACHE = "advanced.clearArtCache"
    const val BATTERY_OPTIMIZATION = "advanced.batteryOptimization"
}
