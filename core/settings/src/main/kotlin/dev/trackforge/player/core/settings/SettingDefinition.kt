package dev.trackforge.player.core.settings

/**
 * One declared setting (§0 registry): generates UI, settings-search index, validation, and
 * JSON export from a single source of truth. Values are string-encoded in Room.
 */
data class SettingDefinition(
    val key: String,
    val section: SettingsSection,
    val title: String,
    val keywords: List<String> = emptyList(),
    val type: SettingControlType,
    /** String-encoded default; empty for action/info/editor that hold no value. */
    val defaultValue: String = "",
    val summary: String? = null,
    /** Dropdown / multi-select choices as (storedValue → label). */
    val options: List<SettingOption> = emptyList(),
    /** Inclusive integer range for sliders stored as ints. */
    val intRange: IntRange? = null,
    /** Step for integer sliders (values snap to `range.first + k × intStep`). */
    val intStep: Int = 1,
    /** Inclusive float range for sliders stored as floats (e.g. dB). */
    val floatRange: ClosedFloatingPointRange<Float>? = null,
    val floatStep: Float = 0.5f,
    /**
     * §19 [R19-03] availability. Non-available keys render disabled with their milestone or
     * "Deferred" label for every control type, so nothing silently does nothing.
     */
    val availability: SettingAvailability = SettingAvailability.Available,
    /**
     * §19 `secret` type ([R19-04], [R4-15], [R19.10-01]): masked text whose value lives as
     * Keystore AES-GCM ciphertext in the SecretStore (core:data), never in the `settings` table,
     * JSON export, logs or settings-search previews. A secret row is a TEXT control with
     * `masked = true`; [secret] reads the same flag.
     */
    val masked: Boolean = false,
    /**
     * Session-scoped value ([R19.13-01]: Reveal private folders): held in memory by its owner,
     * never persisted, never exported. The settings repository ignores writes to it.
     */
    val sessionOnly: Boolean = false,
    /**
     * Legacy stored values that map onto the current encoding (R19-06 "migrate its value"):
     * applied on read and on write, e.g. lyrics font size `m` → `16`.
     */
    val legacyValues: Map<String, String> = emptyMap(),
) {
    /** §19 `secret` row ([R19-04]): stored outside the settings table. */
    val secret: Boolean
        get() = masked

    /** True when the control is interactive (availability = available). */
    val enabled: Boolean
        get() = availability == SettingAvailability.Available

    /** Maps a stored legacy value onto the current encoding; other values pass through. */
    fun migrateValue(raw: String): String = legacyValues[raw] ?: raw

    val searchCorpus: String
        get() = buildString {
            append(title)
            append(' ')
            append(section.title)
            keywords.forEach { append(' '); append(it) }
            summary?.let { append(' '); append(it) }
            options.forEach { append(' '); append(it.label) }
        }
}

/** §19 [R19-03] availability state of a registry key. */
sealed interface SettingAvailability {
    /** Short user-facing label for a disabled row; null when available. */
    val label: String?

    data object Available : SettingAvailability {
        override val label: String? = null
    }

    /** Arrives with a later internal milestone (§3), e.g. `Planned("M4")`. */
    data class Planned(val milestone: String) : SettingAvailability {
        override val label: String = "Arrives in $milestone"
    }

    /** Post-M4 deferred backlog (§0 DEFERRED, §22). */
    data object Deferred : SettingAvailability {
        override val label: String = "Deferred"
    }
}

data class SettingOption(val value: String, val label: String)

enum class SettingControlType {
    TOGGLE,
    SLIDER,
    DROPDOWN,
    MULTI_SELECT,
    LIST_EDITOR,
    FOLDER_PICKER,
    TEXT,
    ACTION,
    EDITOR,
    INFO,
}

/**
 * Root settings entries in plan order (§19 root): Library … Advanced, About & licenses.
 */
enum class SettingsSection(val route: String, val title: String, val order: Int) {
    LIBRARY("library", "Library", 0),
    VARIANTS("variants", "Variants & Stems", 1),
    PLAYBACK("playback", "Playback & Queue", 2),
    AUDIO("audio", "Audio Engine", 3),
    EQ_REVERB("eq", "EQ & Reverb", 4),
    PRACTICE("practice", "Practice", 5),
    SEARCH("search", "Search", 6),
    INTERFACE("interface", "Interface", 7),
    VISUALIZER("visualizer", "Visualizer", 8),
    METADATA("metadata", "Metadata, Lyrics & Online", 9),
    STATS("stats", "Stats", 10),
    DEVICES("devices", "Devices & Automation", 11),
    PRIVACY("privacy", "Privacy", 12),
    BACKUP("backup", "Backup", 13),
    ADVANCED("advanced", "Advanced", 14),
    ABOUT("about", "About & licenses", 15),
    ;

    companion object {
        val ordered: List<SettingsSection> = entries.sortedBy { it.order }
    }
}
