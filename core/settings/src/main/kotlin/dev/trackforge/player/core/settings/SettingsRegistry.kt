package dev.trackforge.player.core.settings

/**
 * Complete §19 settings inventory declared once. Keys used by code consumers are mirrored in
 * [SettingsKeys] with identical string values — do not diverge.
 */
object SettingsRegistry {

    val all: List<SettingDefinition> = buildRegistry().map { def ->
        SettingsAvailability.overrides[def.key]?.let { def.copy(availability = it) } ?: def
    }

    /**
     * §19 "internal" keys: registry-declared state with no UI, excluded from settings search,
     * included in JSON export unless [deviceLocal]. Values are opaque strings owned by their store.
     */
    val internal: List<String> = listOf(
        SettingsKeys.ACTIVE_STEM_PROFILE_ID,
        SettingsKeys.SETUP_COMPLETED,
        "reverb.library",
        // §19.11 / §4 [R4-10] [R19.11-04]: Clear history moves this watermark (epoch ms; blank =
        // never cleared). Recently played reads it; play_events and stats are never deleted.
        SettingsKeys.HISTORY_CLEARED_BEFORE,
        // §4 daily_stats [R14-11]: the idempotent rollup job's persisted watermark (epoch ms).
        SettingsKeys.STATS_ROLLUP_WATERMARK,
        // §7 [R7-20] / §19.7: typed, versioned recent-searches list (RecentSearches codec).
        SettingsKeys.RECENT_SEARCH_QUERIES,
    )

    /**
     * [internal] keys that JSON export omits and import rejects (§19 types: internal keys are "included
     * in export only where stated"). The watermarks describe this device's `play_events`, so an
     * imported one would hide history or make the rollup skip days; recent searches are private.
     */
    val deviceLocal: Set<String> = setOf(
        SettingsKeys.HISTORY_CLEARED_BEFORE,
        SettingsKeys.STATS_ROLLUP_WATERMARK,
        SettingsKeys.RECENT_SEARCH_QUERIES,
    )

    /**
     * Defaults of the [internal] keys (string-encoded). Keys absent here default to blank.
     * Kept beside [internal] so the settings inventory (R21.3-42) can assert them.
     */
    val internalDefaults: Map<String, String> = mapOf(
        SettingsKeys.RECENT_SEARCH_QUERIES to RecentSearches.encode(emptyList()),
    )

    private val byKey: Map<String, SettingDefinition> = all.associateBy { it.key }

    fun get(key: String): SettingDefinition? = byKey[key]

    fun isInternal(key: String): Boolean = key in internal

    /**
     * Keys deleted by an amendment (R19-06): stored values are ignored on read, rejected on
     * write and excluded from export. `meta.geniusKey`: R19.10-02. The global Instrumentals /
     * Stems root pickers were superseded by typed Music roots (§19.1).
     */
    val removed: Set<String> = setOf(
        "meta.geniusKey",
        "library.instrumentalsRoot",
        "library.stemsRoot",
        // §19.10 [R19.10-06]: tag backups before the first write are unconditional; the toggle
        // became the always-on info row `meta.backupTagsInfo`.
        "meta.backupTagsBeforeWrite",
    )

    fun isRemoved(key: String): Boolean = key in removed

    /** §19 `secret` keys ([R19-04], [R4-15]): stored only in the Keystore-backed SecretStore. */
    val secretKeys: Set<String> by lazy { all.filter { it.secret }.map { it.key }.toSet() }

    fun isSecret(key: String): Boolean = key in secretKeys

    /** SecretStore keys without a settings row: written by a sign-in flow, never exported or shown. */
    val internalSecrets: Set<String> = setOf(SettingsKeys.PLEX_SESSION)

    /**
     * Removed keys whose stored value must be erased on upgrade (R19.10-02: the Genius secret).
     * Other removed keys are only ignored (R19-06), so their values stay available to a later
     * migration (e.g. the old root pickers into typed Music roots).
     */
    val purgeOnUpgrade: Set<String> = setOf("meta.geniusKey", "meta.backupTagsBeforeWrite")

    fun require(key: String): SettingDefinition =
        byKey[key] ?: error("Unknown setting key: $key")

    fun forSection(section: SettingsSection): List<SettingDefinition> =
        all.filter { it.section == section }

    private fun buildRegistry(): List<SettingDefinition> = buildList {
        // --- 19.1 Library -------------------------------------------------------
        section(SettingsSection.LIBRARY) {
            editor(
                key = "library.musicRoots",
                title = "Music roots",
                summary = "Add, remove, and reorder SAF library trees",
                keywords = listOf("roots", "folders", "saf", "library"),
            )
            dropdown(
                key = SettingsKeys.VARIANT_MAPPING,
                title = "Variant mapping",
                default = "global",
                options = listOf(
                    opt("global", "Global pair"),
                    opt("per_root", "Per-main-root mapping"),
                ),
                keywords = listOf("mapping", "instrumental", "stems"),
            )
            action("library.runSetup", "Run setup again", summary = "Reopens the first-run Setup flow", keywords = listOf("setup", "onboarding", "first run"))
            action(
                "library.quickRescan",
                "Quick rescan",
                summary = "Only new, changed and missing files",
                keywords = listOf("scan", "rescan", "quick", "diff"),
            )
            action(
                "library.fullRescan",
                "Full rescan",
                summary = "Re-reads tags of every file",
                keywords = listOf("scan", "rescan", "full", "tags"),
            )
            toggle("library.scanOnLaunch", "Scan on launch", default = true, keywords = listOf("startup", "scan"))
            toggle(
                key = SettingsKeys.WATCH_FOR_CHANGES,
                title = "Watch for changes",
                default = true,
                keywords = listOf("inotify", "watch", "mediastore"),
            )
            toggle(
                key = SettingsKeys.RESPECT_NOMEDIA,
                title = "Respect .nomedia",
                default = true,
                keywords = listOf("nomedia", "hide"),
            )
            listEditor(
                key = SettingsKeys.IGNORE_PATTERNS,
                title = "Ignore patterns",
                default = "[]",
                summary = "Glob patterns excluded from scanning",
                keywords = listOf("glob", "ignore", "exclude"),
            )
            toggle(
                key = SettingsKeys.MINIMUM_DURATION_FILTER_ENABLED,
                title = "Minimum duration filter",
                default = false,
                keywords = listOf("duration", "short", "skip"),
            )
            slider(
                key = SettingsKeys.MINIMUM_DURATION_SECONDS,
                title = "Minimum duration",
                default = 0,
                range = 0..60,
                summary = "Seconds; used when the filter is on",
                keywords = listOf("duration", "seconds"),
            )
            toggle(
                key = SettingsKeys.PREFER_CUE_SPLIT,
                title = "Prefer cue-split tracks",
                default = true,
                keywords = listOf("cue", "cuesheet"),
            )
            toggle(
                key = SettingsKeys.HIDE_CUE_SOURCE,
                title = "Hide cue source file",
                default = true,
                keywords = listOf("cue", "source"),
            )
            dropdown(
                key = "library.cueSourcePrecedence",
                title = "Cue source precedence",
                default = "sidecar",
                options = listOf(opt("sidecar", "Sidecar"), opt("embedded", "Embedded")),
                summary = "The other source is used when the preferred one is absent",
                keywords = listOf("cue", "embedded", "sidecar"),
            )
            editor("library.folderRules", "Folder Rules", summary = "Per-folder flags and recursion", keywords = listOf("flags", "private", "shuffle", "search", "stats"))
            editor("library.tagMask", "Tag mask (per folder)", summary = "Enable/disable tag fields with derivation fallback", keywords = listOf("tags", "mask", "filename"))
            dropdown(
                key = "library.compilationDisplay",
                title = "Default compilation display",
                default = "auto",
                options = listOf(
                    opt("auto", "Auto"),
                    opt("always", "Always per-track artists"),
                    opt("never", "Never"),
                ),
                keywords = listOf("compilation", "various", "artists"),
            )
            editor("library.health", "Library Health", summary = "Orphans, duplicates, missing files, broken cues", keywords = listOf("health", "orphan", "duplicate", "missing"))
            slider(
                key = "library.stemSilenceThresholdDb",
                title = "Stem silence audit threshold",
                default = -50,
                range = -90..-20,
                summary = "dB; quieter = more aggressive silence detection for stem space audit",
                keywords = listOf("stem", "silence", "threshold", "space"),
            )
            slider(
                key = "library.stemSilenceMaxTrimSec",
                title = "Stem silence audit max trim",
                default = 60,
                range = 1..300,
                summary = "Seconds scanned at each end of a stem file",
                keywords = listOf("stem", "silence", "trim", "space"),
            )
            action(
                key = "library.stemSilenceScan",
                title = "Scan stems for reclaimable silence",
                summary = "Writes .trackforge/stem-silence.json (+ .md) under each Stems root; never trims audio",
                keywords = listOf("stem", "silence", "scan", "space", "audit"),
            )
        }

        // --- 19.2 Variants & Stems ----------------------------------------------
        section(SettingsSection.VARIANTS) {
            dropdown(
                key = "variants.startupMode",
                title = "Startup variant mode",
                default = "resume",
                options = listOf(opt("resume", "Resume last"), opt("main", "Always Main")),
                keywords = listOf("startup", "mode", "instrumental", "stems"),
            )
            dropdown(
                key = SettingsKeys.MISSING_VARIANT_BEHAVIOR,
                title = "Missing variant behavior",
                default = "fallback_main",
                options = listOf(opt("fallback_main", "Fall back to Main"), opt("skip", "Auto-skip song")),
                keywords = listOf("missing", "fallback"),
            )
            toggle("variants.indicator", "Variant indicator", default = true, keywords = listOf("badge", "inst", "stems"))
            listEditor(
                key = SettingsKeys.INSTRUMENTAL_SUFFIXES,
                title = "Instrumental suffixes",
                default = """[" (Instrumental)"]""",
                summary = "Per-segment, case-insensitive",
                keywords = listOf("suffix", "instrumental", "matching"),
            )
            listEditor(
                key = SettingsKeys.STEMS_SUFFIXES,
                title = "Stems suffixes",
                default = """[" (Stems)"]""",
                summary = "Per-segment, case-insensitive",
                keywords = listOf("suffix", "stems", "matching"),
            )
            toggle(
                key = SettingsKeys.LENIENT_IGNORE_LEADING_TRACK_NUMBERS,
                title = "Lenient: ignore leading track numbers",
                default = false,
                summary = "Strip leading track numbers when matching variants",
                keywords = listOf("lenient", "track", "number", "matching"),
            )
            info(
                key = "variants.suffixRuleInfo",
                title = "Suffix matching rule",
                summary = "Suffixes are matched per path segment (folder or file name), case-insensitively",
                keywords = listOf("suffix", "segment", "matching"),
            )
            toggle(
                key = SettingsKeys.DETECT_STEM_PACKS,
                title = "Detect stem packs in main roots",
                default = true,
                summary = "On: a MAIN folder that looks like a stem pack is listed in Library Health instead of indexed as songs",
                keywords = listOf("stem", "pack", "health", "main"),
            )
            // §19.2 per-item slider stored per instrumental / stem set as offsetSamples (§4); the
            // registry row carries the range for the editor. "Unset" (scan estimate when
            // confident, else 0) is the per-item null; 0 is the slider's neutral position.
            slider(
                key = SettingsKeys.VARIANT_OFFSET_NUDGE_MS,
                title = "Variant offset nudge",
                default = 0,
                range = -2000..2000,
                summary = "Per instrumental / stem set, ms; unset uses the scan estimate",
                keywords = listOf("offset", "nudge", "sync", "latency", "variant"),
            )
            editor("variants.stemRegistry", "Stem Registry", summary = "Names, icons, colors, aliases", keywords = listOf("registry", "vocals", "drums", "bass"))
            dropdown(
                key = "variants.unknownStemAppearance",
                title = "Unknown stem appearance",
                default = "generic",
                options = listOf(opt("generic", "Generic icon + gray")),
                keywords = listOf("unknown", "stem"),
            )
            dropdown(
                key = "variants.faderOrder",
                title = "Fader order",
                default = "registry",
                options = listOf(opt("registry", "Registry order"), opt("file", "File order")),
                keywords = listOf("fader", "order", "mixer"),
            )
            dropdown(
                key = "variants.enterStemsState",
                title = "Enter-Stems state",
                default = "saved_else_flat",
                options = listOf(opt("saved_else_flat", "Saved mix, else flat"), opt("always_flat", "Always flat")),
                keywords = listOf("mix", "stems", "flat"),
            )
            dropdown(
                key = "variants.soloMode",
                title = "Solo mode",
                default = "additive",
                options = listOf(opt("additive", "Additive"), opt("exclusive", "Exclusive")),
                keywords = listOf("solo", "mixer"),
            )
            editor("variants.stemProfiles", "Stem profiles", summary = "Global profiles such as Drumless", keywords = listOf("profile", "drumless", "mute"))
            info(
                key = "variants.absentStemInfo",
                title = "Absent stems",
                summary = "A profile entry for a stem the song does not have is ignored",
                keywords = listOf("profile", "absent", "missing", "stem"),
            )
            slider(
                key = "variants.switchCrossfadeMs",
                title = "Variant-switch crossfade",
                default = 30,
                range = 0..200,
                summary = "Milliseconds",
                keywords = listOf("crossfade", "switch", "ms"),
            )
        }

        // --- 19.3 Playback & Queue ----------------------------------------------
        section(SettingsSection.PLAYBACK) {
            dropdown(
                key = "playback.tapAction",
                title = "Tap action on song",
                default = "play_in_context",
                options = listOf(
                    opt("play_in_context", "Play in context"),
                    opt("play_only", "Play only"),
                    opt("enqueue", "Enqueue"),
                    opt("ask", "Ask"),
                ),
                keywords = listOf("tap", "play", "queue"),
            )
            dropdown(
                key = "playback.playNextInsertion",
                title = "Play-next insertion",
                default = "after_last_play_next",
                options = listOf(
                    opt("after_last_play_next", "After last play-next item"),
                    opt("immediate", "Immediately next"),
                ),
                keywords = listOf("play next", "queue"),
            )
            toggle("playback.persistentQueue", "Persistent queue", default = true, keywords = listOf("queue", "persist"))
            toggle("playback.autoContinue", "Auto-continue into context after queue", default = true, keywords = listOf("auto", "context", "queue"))
            dropdown(
                key = "playback.shuffleMode",
                title = "Shuffle mode",
                default = "songs",
                options = listOf(
                    opt("songs", "Songs"),
                    opt("album_blocks", "Album blocks"),
                    opt("artist_blocks", "Artist blocks"),
                    opt("within_context", "Within context"),
                ),
                keywords = listOf("shuffle"),
            )
            slider("playback.antiRepeatWindow", "Anti-repeat window", default = 32, range = 0..500, keywords = listOf("shuffle", "repeat", "window"))
            toggle("playback.reshuffleOnWrap", "Reshuffle on wrap", default = true, keywords = listOf("shuffle", "wrap"))
            info(
                key = "playback.shuffleExclusionsInfo",
                title = "Shuffle exclusions",
                summary = "Global shuffle skips EXCL_SHUFFLE folders; explicit in-folder shuffle works normally",
                keywords = listOf("shuffle", "exclude", "folder"),
            )
            dropdown(
                key = "playback.repeat",
                title = "Repeat",
                default = "off",
                options = listOf(opt("off", "Off"), opt("queue", "Queue"), opt("one", "One")),
                keywords = listOf("repeat", "loop"),
            )
            toggle("playback.resumeOnLaunch", "Resume on launch", default = true, keywords = listOf("resume", "startup"))
            toggle("playback.longTrackMemory", "Long-track position memory", default = true, keywords = listOf("position", "long", "memory"))
            slider("playback.longTrackThresholdMin", "Long-track threshold (minutes)", default = 10, range = 1..180, keywords = listOf("threshold", "minutes"))
            toggle("playback.gapless", "Gapless", default = true, keywords = listOf("gapless"))
            slider("playback.crossfadeManualSec", "Crossfade: manual skip", default = 0, range = 0..10, summary = "Seconds; 0 = off", keywords = listOf("crossfade", "manual"))
            slider("playback.crossfadeShuffleSec", "Crossfade: shuffle advance", default = 0, range = 0..10, summary = "Seconds; 0 = off", keywords = listOf("crossfade", "shuffle"))
            slider("playback.crossfadeNaturalSec", "Crossfade: natural end", default = 0, range = 0..10, summary = "Seconds; 0 = off", keywords = listOf("crossfade", "end"))
            toggle("playback.skipCrossfadeGapless", "Skip crossfade on gapless albums & cue", default = true, keywords = listOf("crossfade", "gapless", "cue"))
            toggle("playback.silenceSkip", "Silence skip", default = false, keywords = listOf("silence", "trim"))
            slider("playback.silenceThresholdDb", "Silence threshold (dB)", default = -60, range = -90..-20, keywords = listOf("silence", "threshold"))
            slider("playback.silenceMaxTrimSec", "Silence max trim (s/end)", default = 5, range = 0..30, keywords = listOf("silence", "trim"))
            editor("playback.sleepTimerDefaults", "Sleep timer defaults", summary = "Duration, fade, finish-current-track", keywords = listOf("sleep", "timer"))
        }

        // --- 19.4 Audio Engine --------------------------------------------------
        section(SettingsSection.AUDIO) {
            // JSON list of OutputProfile (value in Room); empty → store seeds SPEAKER/WIRED/USB.
            editor(
                "audio.outputProfiles",
                "Output profiles",
                summary = "Per-device EQ/reverb binding, RG offset, limiter, balance/width/mono, sample-rate override",
                keywords = listOf("output", "profile", "bluetooth", "usb", "route"),
            )
            info(
                key = "audio.volumeInfo",
                title = "Volume",
                summary = "No in-app volume: hardware keys, the system panel and Bluetooth drive the media volume. Per-device volume lives in Per-device rules",
                keywords = listOf("volume", "loudness", "stream"),
            )
            dropdown(
                key = "audio.aaudioPerfMode",
                title = "AAudio performance mode",
                default = "auto",
                options = listOf(opt("auto", "Auto"), opt("low_latency", "Low latency"), opt("power_saving", "Power saving")),
                keywords = listOf("aaudio", "latency", "oboe"),
            )
            dropdown(
                key = "audio.sampleRate",
                title = "Sample rate",
                default = "match_source",
                options = listOf(
                    opt("match_source", "Match source"),
                    opt("44100", "44.1 kHz"),
                    opt("48000", "48 kHz"),
                    opt("88200", "88.2 kHz"),
                    opt("96000", "96 kHz"),
                    opt("176400", "176.4 kHz"),
                    opt("192000", "192 kHz"),
                ),
                keywords = listOf("sample rate", "hz"),
            )
            info(
                key = "audio.engineRateCapInfo",
                title = "Engine rate cap",
                summary = "192 kHz; higher sources are resampled to the highest supported rate at or below the cap",
                keywords = listOf("sample rate", "cap", "192"),
            )
            dropdown(
                key = "audio.bitDepth",
                title = "Bit depth",
                default = "auto",
                options = listOf(opt("auto", "Auto"), opt("16", "16"), opt("24", "24"), opt("32f", "32-float")),
                keywords = listOf("bit depth", "bits"),
            )
            toggle("audio.dither", "Dither (16-bit out)", default = true, summary = "TPDF dither only on 16-bit output", keywords = listOf("dither", "tpdf"))
            dropdown(
                key = "audio.resamplerQuality",
                title = "Resampler quality",
                default = "balanced",
                options = listOf(opt("fast", "Fast"), opt("balanced", "Balanced"), opt("audiophile", "Audiophile")),
                keywords = listOf("soxr", "resampler"),
            )
            dropdown(
                key = "audio.bufferSize",
                title = "Buffer size",
                default = "auto",
                // §19.4: Auto (= 2× burst or the framework default) · 1 / 2 / 4 / 8 bursts (BN-263).
                options = listOf(
                    opt("auto", "Auto"),
                    opt("1x", "1 burst"),
                    opt("2x", "2 bursts"),
                    opt("4x", "4 bursts"),
                    opt("8x", "8 bursts"),
                ),
                keywords = listOf("buffer", "frames", "burst"),
            )
            dropdown(
                key = "audio.replayGainMode",
                title = "ReplayGain mode",
                default = "smart",
                options = listOf(opt("off", "Off"), opt("track", "Track"), opt("album", "Album"), opt("smart", "Smart")),
                keywords = listOf("replaygain", "rg", "r128"),
            )
            floatSlider("audio.rgPreampDb", "RG preamp", default = 0f, range = -15f..15f, summary = "dB", keywords = listOf("replaygain", "preamp"))
            floatSlider("audio.noRgPreampDb", "No-RG preamp", default = 0f, range = -15f..15f, summary = "dB when no RG data", keywords = listOf("replaygain", "preamp"))
            toggle("audio.clipProtection", "Clip protection", default = true, keywords = listOf("clip", "peak"))
            toggle("audio.r128Support", "R128 tag support", default = true, keywords = listOf("r128", "ebur128"))
            toggle(
                "audio.limiter",
                "Limiter",
                default = true,
                summary = "An output profile set to On/Off overrides this while its route is active",
                keywords = listOf("limiter"),
            )
            floatSlider("audio.limiterCeilingDb", "Limiter ceiling", default = -0.5f, range = -6f..0f, floatStep = 0.1f, summary = "dBFS", keywords = listOf("limiter", "ceiling"))
            info(
                key = "audio.processingChainInfo",
                title = "Processing chain",
                summary = "trim → RG → stretch → EQ → reverb → spatial → limiter → dither (fixed order)",
                keywords = listOf("dsp", "chain", "pipeline"),
            )
        }

        // --- 19.5 EQ & Reverb ---------------------------------------------------
        section(SettingsSection.EQ_REVERB) {
            toggle("eq.enabled", "Equalizer", default = false, summary = "Used by output profiles whose EQ is Follow global", keywords = listOf("eq", "equalizer"))
            editor("eq.bandEditor", "Band editor", summary = "Up to 16 parametric bands + preamp", keywords = listOf("bands", "parametric", "q"))
            toggle("eq.spectrumOverlay", "Spectrum overlay", default = false, keywords = listOf("spectrum", "fft"))
            editor("eq.presets", "EQ presets", summary = "Save/load; import/export .wseq; AutoEq import", keywords = listOf("preset", "wseq", "autoeq"))
            toggle("reverb.enabled", "Reverb", default = false, summary = "Used by output profiles whose reverb is Follow global", keywords = listOf("reverb"))
            editor("reverb.params", "Reverb preset + params", summary = "Room/Studio/Hall/Plate/Cathedral; decay, damping…", keywords = listOf("reverb", "plate", "hall"))
        }

        // --- 19.6 Practice ------------------------------------------------------
        section(SettingsSection.PRACTICE) {
            toggle("practice.memory", "Per-song practice memory", default = true, summary = "Remembers tempo, pitch, loops, markers, mix, trim, BPM, notes", keywords = listOf("practice", "memory"))
            dropdown(
                key = "practice.tempoFineStep",
                title = "Tempo fine step",
                default = "0.5",
                options = listOf(opt("0.5", "0.5%"), opt("1", "1%"), opt("2", "2%")),
                keywords = listOf("tempo", "step"),
            )
            toggle("practice.formantPreserve", "Formant preserve", default = true, keywords = listOf("formant", "pitch"))
            dropdown(
                key = "practice.loopNudgeStep",
                title = "Loop nudge step",
                default = "10",
                options = listOf(opt("5", "5 ms"), opt("10", "10 ms"), opt("25", "25 ms"), opt("50", "50 ms")),
                keywords = listOf("loop", "nudge"),
            )
            dropdown(
                key = "practice.defaultLoopCount",
                title = "Default loop count",
                default = "inf",
                options = listOf(opt("inf", "∞"), opt("2", "2"), opt("4", "4"), opt("8", "8"), opt("16", "16")),
                keywords = listOf("loop", "count"),
            )
            editor("practice.speedTrainerDefaults", "Speed trainer defaults", summary = "Start %, increment, passes, target, on-complete", keywords = listOf("trainer", "speed"))
            dropdown(
                key = "practice.countInBars",
                title = "Count-in bars",
                default = "1",
                options = listOf(opt("0", "0"), opt("1", "1"), opt("2", "2"), opt("3", "3"), opt("4", "4")),
                keywords = listOf("count-in", "metronome"),
            )
            dropdown(
                key = "practice.metronomeSound",
                title = "Metronome sound",
                default = "woodblock",
                options = listOf(opt("woodblock", "Woodblock"), opt("click", "Click"), opt("beep", "Beep")),
                keywords = listOf("metronome", "sound"),
            )
            slider("practice.metronomeVolume", "Metronome volume", default = 80, range = 0..100, summary = "Percent", keywords = listOf("metronome", "volume"))
            toggle("practice.metronomeFlash", "Metronome visual flash", default = true, keywords = listOf("metronome", "flash"))
            toggle("practice.tapTempoSavesBpm", "Tap-tempo saves BPM", default = true, keywords = listOf("tap", "tempo", "bpm"))
            dropdown(
                key = "practice.waveformGeneration",
                title = "Waveform generation",
                default = "on_demand",
                options = listOf(opt("on_demand", "On-demand + cache"), opt("pregenerate", "Pre-generate on scan")),
                keywords = listOf("waveform", "cache"),
            )
            slider("practice.waveformCacheMb", "Waveform cache limit", default = 500, range = 50..2000, summary = "MB", keywords = listOf("waveform", "cache", "mb"))
            toggle("practice.waveformLrSplit", "Waveform L/R split", default = false, keywords = listOf("waveform", "stereo"))
            slider("practice.jumpBackSec", "Jump-back amount", default = 5, range = 1..60, summary = "Seconds", keywords = listOf("jump", "back", "seek"))
        }

        // --- 19.7 Search --------------------------------------------------------
        section(SettingsSection.SEARCH) {
            info("search.rankingInfo", "Ranking", summary = "Strict tier order: exact title → prefix → whole word → artist/album → other tags → path", keywords = listOf("ranking", "tiers"))
            info("search.variantCollapsingInfo", "Variant collapsing", summary = "Only canonical songs appear in search; variants never do", keywords = listOf("variants", "search"))
            info("search.folderExclusionsInfo", "Folder exclusions", summary = "EXCL_SEARCH and unrevealed PRIVATE folders are filtered at query time", keywords = listOf("exclude", "private", "search"))
            toggle("search.typoTolerance", "Typo tolerance", default = true, keywords = listOf("fuzzy", "typo", "levenshtein"))
            toggle("search.diacriticFolding", "Diacritic folding", default = true, keywords = listOf("diacritic", "accents"))
            toggle("search.indexFilenames", "Index filenames", default = true, summary = "Weighted below tags", keywords = listOf("filename", "path", "index"))
            toggle("search.recentSearches", "Recent searches", default = true, keywords = listOf("history", "recent"))
            action("search.clearRecent", "Clear recent searches", keywords = listOf("clear", "history"))
            toggle("search.liveAsYouType", "Live search-as-you-type", default = true, keywords = listOf("live", "debounce"))
        }

        // --- 19.8 Interface -----------------------------------------------------
        section(SettingsSection.INTERFACE) {
            dropdown(
                key = "ui.theme",
                title = "Theme",
                default = "system",
                options = listOf(opt("system", "System"), opt("light", "Light"), opt("dark", "Dark")),
                keywords = listOf("theme", "dark", "light"),
            )
            toggle("ui.amoled", "AMOLED true black", default = false, summary = "Applies to dark theme", keywords = listOf("amoled", "black"))
            toggle("ui.dynamicColor", "Material You dynamic color", default = true, keywords = listOf("material you", "dynamic"))
            toggle("ui.accentFromArt", "Accent from album art", default = false, keywords = listOf("accent", "art", "color"))
            editor(
                "ui.libraryTabs",
                "Library views",
                summary = "Reorder/hide Artists, Albums, Songs (at least one). Folders, Playlists and Search are fixed destinations; Queue is in the toolbar",
                keywords = listOf("tabs", "views", "navigation", "artists", "albums", "songs"),
            )
            dropdown(
                key = "ui.density",
                title = "Per-view density",
                default = "comfortable",
                options = listOf(opt("compact", "Compact"), opt("comfortable", "Comfortable"), opt("spacious", "Spacious")),
                keywords = listOf("density", "list"),
            )
            dropdown(
                key = "ui.gridColumns",
                title = "Per-view grid columns",
                default = "auto",
                options = listOf(opt("auto", "Auto"), opt("2", "2"), opt("3", "3"), opt("4", "4")),
                keywords = listOf("grid", "columns"),
            )
            toggle(
                key = SettingsKeys.IGNORE_ARTICLES,
                title = "Ignore leading articles",
                default = true,
                summary = "The / A / An stripped from sort keys; display text and search are unchanged",
                keywords = listOf("articles", "the", "sort", "sorting"),
            )
            toggle("ui.fastScroll", "Fast scroll", default = true, keywords = listOf("fast", "scroll", "alpha"))
            toggle("ui.formatBadges", "Format badges", default = true, keywords = listOf("flac", "badge", "format"))
            toggle("ui.npVariantPill", "NP: variant pill", default = true, keywords = listOf("now playing", "variant"))
            toggle("ui.npTechReadout", "NP: tech readout", default = true, keywords = listOf("now playing", "tech"))
            toggle("ui.npRating", "NP: rating", default = true, keywords = listOf("rating", "stars"))
            toggle("ui.npFavorite", "NP: favorite", default = true, keywords = listOf("favorite", "heart"))
            toggle("ui.npSecondaryRow", "NP: secondary row", default = true, keywords = listOf("jump-back", "eq", "queue"))
            toggle("ui.npLyricsButton", "NP: lyrics button", default = true, keywords = listOf("lyrics"))
            toggle("ui.npQueuePeek", "NP: queue peek", default = true, keywords = listOf("queue", "swipe"))
            dropdown(
                key = "ui.seekbarStyle",
                title = "NP: seekbar style",
                default = "bar",
                options = listOf(opt("bar", "Bar"), opt("waveform", "Waveform")),
                keywords = listOf("seekbar", "waveform"),
            )
            dropdown(
                key = "ui.ambientVisualizer",
                title = "NP: ambient visualizer",
                default = "off",
                options = listOf(opt("off", "Off"), opt("behind_art", "Behind art"), opt("full", "Full")),
                keywords = listOf("visualizer", "ambient"),
            )
            toggle("ui.gestureArtSwipe", "Gesture: art swipe prev-next", default = true, keywords = listOf("gesture", "swipe"))
            dropdown(
                key = "ui.gestureDoubleTap",
                title = "Gesture: double-tap art",
                default = "favorite",
                options = listOf(opt("favorite", "Favorite"), opt("play_pause", "Play/pause"), opt("none", "None")),
                keywords = listOf("gesture", "double-tap"),
            )
            toggle("ui.gestureLongPressMenu", "Gesture: long-press art quick menu", default = true, keywords = listOf("gesture", "long-press"))
            toggle("ui.gestureFineScrub", "Gesture: seekbar fine scrub", default = true, keywords = listOf("scrub", "seek"))
            toggle(
                "ui.lockScreenArt",
                "Artwork on system surfaces",
                default = true,
                summary = "Lock screen, notification and Android Auto art; private items always show generic art",
                keywords = listOf("lock screen", "art", "notification", "artwork"),
            )
            dropdown(
                key = "ui.notificationSlot1",
                title = "Notification custom slot 1",
                default = "jump_back",
                options = listOf(
                    opt("jump_back", "Jump-back"),
                    opt("favorite", "Favorite"),
                    opt("variant_cycle", "Variant cycle"),
                    opt("none", "None"),
                ),
                keywords = listOf("notification", "slot"),
            )
            dropdown(
                key = "ui.notificationSlot2",
                title = "Notification custom slot 2",
                default = "favorite",
                options = listOf(
                    opt("jump_back", "Jump-back"),
                    opt("favorite", "Favorite"),
                    opt("variant_cycle", "Variant cycle"),
                    opt("none", "None"),
                ),
                keywords = listOf("notification", "slot"),
            )
            editor("ui.widgetOptions", "Widget options", summary = "Per-widget theme and transparency", keywords = listOf("widget"))
            toggle("ui.haptics", "Haptics", default = true, keywords = listOf("haptic", "vibration"))
            toggle("ui.keepScreenOnPractice", "Keep screen on in practice", default = true, keywords = listOf("screen", "practice"))
        }

        // --- 19.9 Visualizer ----------------------------------------------------
        section(SettingsSection.VISUALIZER) {
            editor("viz.presetBrowser", "Preset browser", summary = "Bundled + user presets per family", keywords = listOf("preset", "geometric", "particle", "psychedelic"))
            slider("viz.ambientOpacity", "Ambient opacity", default = 25, range = 0..100, summary = "Percent", keywords = listOf("opacity", "ambient"))
            toggle("viz.autoCycle", "Auto-cycle presets", default = false, keywords = listOf("cycle", "auto"))
            slider("viz.autoCycleIntervalSec", "Auto-cycle interval", default = 60, range = 15..600, summary = "Seconds; used while Auto-cycle presets is on", keywords = listOf("cycle", "interval"))
            toggle("viz.beatTransitions", "Beat-reactive transitions", default = true, keywords = listOf("beat", "transition"))
            editor("viz.presetEditor", "Preset editor", summary = "Family params, palette, FFT routing", keywords = listOf("editor", "wsviz"))
            dropdown(
                key = "viz.fpsCap",
                title = "FPS cap",
                default = "60",
                options = listOf(opt("30", "30"), opt("60", "60"), opt("120", "120")),
                keywords = listOf("fps", "performance"),
            )
            slider("viz.resolutionScale", "Resolution scale", default = 100, range = 50..100, summary = "Percent", keywords = listOf("resolution", "scale"))
            dropdown(
                key = "viz.batterySaver",
                title = "Battery saver behavior",
                default = "reduce",
                options = listOf(opt("reduce", "Reduce"), opt("off", "Off")),
                keywords = listOf("battery", "saver"),
            )
            toggle("viz.thermalFallback", "Thermal auto-fallback", default = true, keywords = listOf("thermal", "heat"))
            info(
                key = "viz.photosensitivityInfo",
                title = "Photosensitivity & reduced motion",
                summary = "A notice is shown before the first Psychedelic preset; with reduced motion the visualizer uses a non-flashing preset",
                keywords = listOf("photosensitivity", "flashing", "motion", "epilepsy"),
            )
            action("viz.importPreset", "Import preset", keywords = listOf("import", "wsviz"))
            action("viz.exportPreset", "Export preset", keywords = listOf("export", "wsviz"))
        }

        // --- 19.10 Metadata, Lyrics & Online ------------------------------------
        section(SettingsSection.METADATA) {
            info("meta.musicBrainzInfo", "MusicBrainz", summary = "Keyless; compliant User-Agent; ≤1 req/s", keywords = listOf("musicbrainz", "mb"))
            toggle("meta.musicBrainzEnabled", "MusicBrainz enabled", default = true, keywords = listOf("musicbrainz"))
            text("meta.discogsToken", "Discogs personal token", masked = true, keywords = listOf("discogs", "token"))
            toggle("meta.lrclibEnabled", "LRCLIB", default = true, summary = "Keyless synced lyrics", keywords = listOf("lrclib", "lyrics"))
            text("meta.musixmatchKey", "Musixmatch API key", masked = true, keywords = listOf("musixmatch"))
            toggle("meta.autoFetchLyrics", "Auto-fetch lyrics", default = false, summary = "Manual per-song button is primary", keywords = listOf("lyrics", "fetch"))
            toggle("meta.saveLrcSidecar", "Save fetched lyrics as .lrc sidecar", default = true, summary = "DB-only fallback for read-only storage", keywords = listOf("lrc", "sidecar"))
            toggle("meta.syncedHighlight", "Synced highlighting", default = true, keywords = listOf("lyrics", "sync"))
            toggle("meta.tapLineToSeek", "Tap-line-to-seek", default = true, keywords = listOf("lyrics", "seek"))
            slider(
                key = SettingsKeys.LYRICS_FONT_SIZE,
                title = "Lyrics font size",
                default = LyricsFontSize.DEFAULT_SP,
                range = LyricsFontSize.MIN_SP..LyricsFontSize.MAX_SP,
                step = LyricsFontSize.STEP_SP,
                summary = "sp",
                keywords = listOf("lyrics", "font", "size", "text"),
                legacyValues = LyricsFontSize.LEGACY_VALUES,
            )
            dropdown(
                key = "meta.legacyTextEncoding",
                title = "Legacy text encoding",
                default = "auto",
                options = listOf(
                    opt("auto", "Auto"),
                    opt("windows-1252", "Windows-1252"),
                    opt("windows-1251", "Windows-1251"),
                    opt("shift_jis", "Shift-JIS"),
                    opt("gbk", "GBK"),
                    opt("big5", "Big5"),
                    opt("euc-kr", "EUC-KR"),
                ),
                summary = "Used only for legacy tags, .cue and .lrc files when detection is not confident",
                keywords = listOf("encoding", "charset", "mojibake", "id3v1"),
            )
            dropdown(
                key = "meta.tagWriteFormat",
                title = "Tag write format",
                default = "id3v24",
                options = listOf(opt("id3v24", "ID3v2.4"), opt("id3v23", "ID3v2.3")),
                keywords = listOf("id3", "tags", "write"),
            )
            info(
                key = "meta.backupTagsInfo",
                title = "Back up original tags before first write",
                summary = "Always on: the original tags of a file are saved before its first tag write",
                keywords = listOf("backup", "tags", "restore"),
            )
            toggle("meta.ratingWriteBack", "Rating write-back to tags", default = false, keywords = listOf("rating", "popm"))
            dropdown(
                key = "meta.artWriteMode",
                title = "Art write mode",
                default = "embed",
                options = listOf(opt("embed", "Embed"), opt("cover_jpg", "cover.jpg")),
                keywords = listOf("art", "cover", "embed"),
            )
        }

        // --- 19.11 Stats --------------------------------------------------------
        section(SettingsSection.STATS) {
            slider(
                key = SettingsKeys.STATS_COUNT_THRESHOLD_PERCENT,
                title = "Count threshold (% listened)",
                default = 50,
                range = 1..100,
                keywords = listOf("play count", "threshold", "percent"),
            )
            slider(
                key = SettingsKeys.STATS_COUNT_THRESHOLD_MINUTES,
                title = "Count threshold (minutes)",
                default = 4,
                range = 1..30,
                keywords = listOf("play count", "threshold", "minutes"),
            )
            info(
                key = "stats.exclusionsInfo",
                title = "Folder & private exclusions",
                // §14 [R14-17] [R14-18]: EXCL_STATS is a reversible query-time filter.
                summary = "Private folders and incognito sessions write nothing. Plays in EXCL_STATS folders are still " +
                    "recorded but hidden from stats and never scrobbled; turning the flag off shows them again. Plays dropped " +
                    "by earlier versions are not recoverable",
                keywords = listOf("stats", "private", "exclude", "incognito"),
            )
            info(
                key = "stats.scrobbleEligibilityInfo",
                title = "Scrobble eligibility",
                summary = "Track longer than 30 s, at least min(50%, 4 min) of source time, once per load; never practice, " +
                    "incognito, private or EXCL_STATS plays",
                keywords = listOf("scrobble", "eligibility", "last.fm", "listenbrainz"),
            )
            toggle("stats.milestoneNotifications", "Milestone notifications", default = true, keywords = listOf("milestone", "badge"))
            toggle("stats.recapCards", "Recap cards", default = true, summary = "Monthly + yearly PNG share", keywords = listOf("recap", "share"))
            action("stats.export", "Export stats", summary = "CSV / JSON", keywords = listOf("export", "csv", "json"))
            action("stats.reset", "Reset stats", summary = "Confirm-gated", keywords = listOf("reset", "clear"))
            action(
                key = SettingsKeys.CLEAR_HISTORY,
                title = "Clear history",
                summary = "Empties Recently played; plays and stats are kept",
                keywords = listOf("history", "recently played", "clear"),
            )
            toggle("stats.nowPlayingBroadcast", "Now-playing broadcast (scrobblers)", default = false, keywords = listOf("scrobble", "broadcast"))
            toggle(
                key = "stats.scrobbleVariants",
                title = "Scrobble instrumental/stems plays",
                default = false,
                summary = "Main plays are always eligible",
                keywords = listOf("scrobble", "instrumental", "stems"),
            )
            text("stats.listenBrainzToken", "ListenBrainz token", masked = true, keywords = listOf("listenbrainz", "scrobble"))
            text("stats.lastfmKey", "Last.fm API key", masked = true, keywords = listOf("lastfm", "last.fm"))
            text("stats.lastfmSecret", "Last.fm API secret", masked = true, keywords = listOf("lastfm", "secret"))
            action("stats.lastfmConnect", "Last.fm connect", keywords = listOf("lastfm", "auth"))
        }

        // --- 19.12 Devices & Automation -----------------------------------------
        section(SettingsSection.DEVICES) {
            editor("devices.perDeviceRules", "Per-device rules", summary = "BT / Wired / USB: auto-resume, autoplay, profile, delay", keywords = listOf("bluetooth", "device", "autoplay"))
            toggle("devices.pauseOnDisconnect", "Pause on disconnect", default = true, keywords = listOf("disconnect", "pause"))
            slider("devices.reconnectGraceSec", "Reconnect grace", default = 15, range = 0..60, summary = "Seconds", keywords = listOf("reconnect", "grace"))
            dropdown(
                key = "devices.buttonSingle",
                title = "Button remap: single",
                default = "play_pause",
                options = headsetButtonOptions(),
                keywords = listOf("headset", "button"),
            )
            dropdown(
                key = "devices.buttonDouble",
                title = "Button remap: double",
                default = "next",
                options = headsetButtonOptions(),
                keywords = listOf("headset", "button"),
            )
            dropdown(
                key = "devices.buttonTriple",
                title = "Button remap: triple",
                default = "previous",
                options = headsetButtonOptions(),
                keywords = listOf("headset", "button"),
            )
            dropdown(
                key = "devices.buttonLong",
                title = "Button remap: long",
                default = "none",
                options = headsetButtonOptions(),
                keywords = listOf("headset", "button"),
            )
            info(
                key = "devices.buttonRemapLimitsInfo",
                title = "Button remap limits",
                summary = "Remapping applies only to raw headset hook / play-pause presses; firmware next/previous pass " +
                    "through; long-press may be taken by the assistant",
                keywords = listOf("headset", "button", "remap", "limits"),
            )
            dropdown(
                key = "devices.transientFocus",
                title = "Transient focus loss",
                default = "duck",
                options = listOf(opt("duck", "Duck"), opt("pause", "Pause")),
                keywords = listOf("audio focus", "duck"),
            )
            slider("devices.duckLevelDb", "Duck level", default = -12, range = -30..0, summary = "dB", keywords = listOf("duck", "volume"))
            toggle("devices.resumeAfterInterruption", "Resume after interruption", default = true, keywords = listOf("resume", "focus"))
            toggle("devices.resumeAfterCall", "Resume after call", default = true, keywords = listOf("resume", "call"))
            toggle("devices.androidAuto", "Android Auto", default = true, keywords = listOf("auto", "car"))
            multiSelect(
                key = "devices.androidAutoTabs",
                title = "Android Auto tabs",
                default = """["artists","albums","playlists","songs"]""",
                options = listOf(
                    opt("artists", "Artists"),
                    opt("albums", "Albums"),
                    opt("playlists", "Playlists"),
                    opt("songs", "Songs"),
                ),
                keywords = listOf("android auto", "browse"),
            )
        }

        // --- 19.13 Privacy ------------------------------------------------------
        section(SettingsSection.PRIVACY) {
            // §19.13 / §16 [R19.13-01]: session-scoped, held in memory by the privacy controller.
            add(
                SettingDefinition(
                    key = SettingsKeys.PRIVACY_REVEAL_PRIVATE,
                    section = SettingsSection.PRIVACY,
                    title = "Reveal private folders",
                    keywords = listOf("reveal", "private", "show", "hidden"),
                    type = SettingControlType.TOGGLE,
                    defaultValue = "false",
                    summary = "For this session only; also on the Music folders screen",
                    sessionOnly = true,
                ),
            )
            editor(
                key = "privacy.privateFoldersInfo",
                title = "Private folders",
                summary = "View-only here; edit via Folder Rules",
                keywords = listOf("private", "folders"),
            )
            dropdown(
                key = "privacy.revealMethod",
                title = "Reveal method",
                default = "session",
                options = listOf(opt("session", "Session toggle"), opt("biometric", "Biometric/PIN")),
                keywords = listOf("reveal", "biometric", "pin"),
            )
            toggle("privacy.autoHideOnScreenOff", "Auto-hide on screen off", default = true, keywords = listOf("hide", "screen off"))
            dropdown(
                key = "privacy.revealDuration",
                title = "Reveal duration",
                default = "until_close",
                options = listOf(
                    opt("until_close", "Until app close"),
                    opt("5", "5 min"),
                    opt("15", "15 min"),
                    opt("60", "60 min"),
                ),
                keywords = listOf("reveal", "duration", "timeout"),
            )
            info(
                key = "privacy.threatModelInfo",
                title = "Privacy threat model",
                summary = "Hides content from someone briefly borrowing the device and from TrackForge's own external " +
                    "surfaces; not from other apps, MediaStore or file access. Nothing is encrypted",
                keywords = listOf("privacy", "threat", "security", "encryption"),
            )
            toggle("privacy.incognito", "Incognito session", default = false, keywords = listOf("incognito", "private"))
            toggle("privacy.autoIncognitoWhenRevealed", "Auto-incognito while private revealed", default = true, keywords = listOf("incognito", "private"))
            toggle("privacy.hideInRecents", "Hide in recents screen", default = false, keywords = listOf("recents", "flag_secure"))
            toggle(
                key = SettingsKeys.PRIVACY_BLOCK_SCREENSHOTS,
                title = "Block screenshots",
                default = false,
                summary = "FLAG_SECURE on every screen",
                keywords = listOf("screenshot", "flag_secure", "screen recording"),
            )
        }

        // --- 19.14 Backup -------------------------------------------------------
        section(SettingsSection.BACKUP) {
            folder("backup.folder", "Backup folder", keywords = listOf("backup", "saf", "wsbak"))
            multiSelect(
                key = "backup.components",
                title = "Components",
                // §19.14 / §20 [R20-03]: component names map 1:1 to the .wsbak manifest.
                default = """["settings","library_rules","ratings","stats","practice","stems","presets","output","lyrics","tag_backups","playlists"]""",
                options = listOf(
                    opt("settings", "Settings"),
                    opt("library_rules", "Library rules"),
                    opt("ratings", "Ratings & favorites"),
                    opt("stats", "Stats"),
                    opt("practice", "Practice"),
                    opt("stems", "Stems"),
                    opt("presets", "Presets"),
                    opt("output", "Output"),
                    opt("lyrics", "Lyrics"),
                    opt("tag_backups", "Tag backups"),
                    opt("playlists", "Playlists"),
                ),
                keywords = listOf("backup", "components"),
            )
            dropdown(
                key = "backup.schedule",
                title = "Schedule",
                default = "off",
                options = listOf(opt("off", "Off"), opt("daily", "Daily"), opt("weekly", "Weekly")),
                keywords = listOf("schedule", "backup"),
            )
            slider("backup.versionsKept", "Versions kept", default = 5, range = 1..20, keywords = listOf("versions", "rotation"))
            action("backup.now", "Back up now", keywords = listOf("backup", "now"))
            action("backup.restore", "Restore", summary = "Per-component restore picker", keywords = listOf("restore"))
            info(
                key = "backup.credentialsInfo",
                title = "Credentials & system backup",
                summary = "API keys and tokens are never backed up (re-enter them after a restore); Android system backup " +
                    "holds only non-sensitive preferences; the art cache is never backed up",
                keywords = listOf("backup", "credentials", "token", "auto backup"),
            )
        }

        // --- 19.15 Advanced -----------------------------------------------------
        section(SettingsSection.ADVANCED) {
            action("advanced.rebuildSearchIndex", "Rebuild search index", keywords = listOf("fts", "index", "rebuild"))
            action("advanced.vacuumDb", "Verify & vacuum DB", keywords = listOf("vacuum", "database"))
            action("advanced.clearWaveformCache", "Clear waveform cache", keywords = listOf("waveform", "cache"))
            action("advanced.clearArtCache", "Clear art cache", keywords = listOf("art", "cache"))
            toggle("advanced.logging", "Logging", default = false, keywords = listOf("log", "debug"))
            action("advanced.exportLogs", "Export logs", keywords = listOf("log", "export"))
            editor("advanced.experimental", "Experimental flags", summary = "Empty at launch", keywords = listOf("experimental", "flags"))
            action("advanced.batteryOptimization", "Battery optimization helper", summary = "OEM allowlist deep-link", keywords = listOf("battery", "optimization"))
            editor(
                key = "advanced.midi",
                title = "MIDI (deferred)",
                summary = "Soundfont manager, polyphony 128, synth gain",
                keywords = listOf("midi", "fluidsynth", "soundfont"),
            )
        }

        // --- 19.16 About & licenses ---------------------------------------------
        section(SettingsSection.ABOUT) {
            info("about.appVersion", "App version", summary = "Build version name and code", keywords = listOf("version", "build", "about"))
            info(
                key = "about.ffmpegNotice",
                title = "FFmpeg notice",
                summary = "FFmpeg LGPLv2.1 statement and the exact configure line of this build",
                keywords = listOf("ffmpeg", "lgpl", "license"),
            )
            editor("about.licenses", "Open-source licenses", summary = "Component list with full license texts", keywords = listOf("licenses", "open source", "oss"))
        }
    }

    private fun MutableList<SettingDefinition>.section(
        section: SettingsSection,
        block: SectionBuilder.() -> Unit,
    ) {
        SectionBuilder(section, this).block()
    }

    private class SectionBuilder(
        private val section: SettingsSection,
        private val out: MutableList<SettingDefinition>,
    ) {
        fun toggle(
            key: String,
            title: String,
            default: Boolean,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.TOGGLE,
                defaultValue = default.toString(),
                summary = summary,
            ),
        )

        fun slider(
            key: String,
            title: String,
            default: Int,
            range: IntRange,
            step: Int = 1,
            summary: String? = null,
            keywords: List<String> = emptyList(),
            legacyValues: Map<String, String> = emptyMap(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.SLIDER,
                defaultValue = default.toString(),
                summary = summary,
                intRange = range,
                intStep = step,
                legacyValues = legacyValues,
            ),
        )

        fun floatSlider(
            key: String,
            title: String,
            default: Float,
            range: ClosedFloatingPointRange<Float>,
            floatStep: Float = 0.5f,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.SLIDER,
                defaultValue = default.toString(),
                summary = summary,
                floatRange = range,
                floatStep = floatStep,
            ),
        )

        fun dropdown(
            key: String,
            title: String,
            default: String,
            options: List<SettingOption>,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.DROPDOWN,
                defaultValue = default,
                summary = summary,
                options = options,
            ),
        )

        fun multiSelect(
            key: String,
            title: String,
            default: String,
            options: List<SettingOption>,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.MULTI_SELECT,
                defaultValue = default,
                summary = summary,
                options = options,
            ),
        )

        fun listEditor(
            key: String,
            title: String,
            default: String,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.LIST_EDITOR,
                defaultValue = default,
                summary = summary,
            ),
        )

        fun folder(
            key: String,
            title: String,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.FOLDER_PICKER,
                defaultValue = "",
                summary = summary,
            ),
        )

        fun text(
            key: String,
            title: String,
            default: String = "",
            masked: Boolean = false,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.TEXT,
                defaultValue = default,
                summary = summary,
                masked = masked,
            ),
        )

        fun action(
            key: String,
            title: String,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.ACTION,
                defaultValue = "",
                summary = summary,
            ),
        )

        fun editor(
            key: String,
            title: String,
            summary: String? = null,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.EDITOR,
                defaultValue = "",
                summary = summary,
            ),
        )

        fun info(
            key: String,
            title: String,
            summary: String,
            keywords: List<String> = emptyList(),
        ) = add(
            SettingDefinition(
                key = key,
                section = section,
                title = title,
                keywords = keywords,
                type = SettingControlType.INFO,
                defaultValue = "",
                summary = summary,
            ),
        )

        fun add(def: SettingDefinition) {
            out += def
        }
    }

    private fun opt(value: String, label: String) = SettingOption(value, label)

    private fun headsetButtonOptions() = listOf(
        opt("play_pause", "Play-pause"),
        opt("next", "Next"),
        opt("previous", "Previous"),
        opt("jump_back", "Jump-back"),
        opt("variant_cycle", "Variant cycle"),
        opt("favorite", "Favorite"),
        opt("none", "None"),
    )
}
