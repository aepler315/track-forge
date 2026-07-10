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
}
