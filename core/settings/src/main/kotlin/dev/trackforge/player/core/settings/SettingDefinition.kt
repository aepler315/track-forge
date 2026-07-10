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
    /** Inclusive float range for sliders stored as floats (e.g. dB). */
    val floatRange: ClosedFloatingPointRange<Float>? = null,
    val floatStep: Float = 0.5f,
    /** When false the control is visible but disabled (e.g. MIDI deferred §19.15). */
    val enabled: Boolean = true,
    /** Mask text input (API tokens). */
    val masked: Boolean = false,
) {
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
 * Root settings categories in ratified order (§19): Library … Advanced.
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
    ;

    companion object {
        val ordered: List<SettingsSection> = entries.sortedBy { it.order }
    }
}
