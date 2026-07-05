package dev.trackforge.player.core.settings

/**
 * Minimal settings registry (§19): each entry is declared once as the source of truth for its
 * key. §0's fuller registry purpose — generating the settings UI, settings-search index, and
 * JSON export from one declaration — is NOT implemented yet; this is the data-layer foundation
 * that later work builds on. Only keys with a real consumer today are declared (§19.1 scanner
 * rules) — do not add speculative keys ahead of a screen or consumer that reads them.
 */
object SettingsKeys {
    const val INSTRUMENTAL_SUFFIXES = "library.instrumentalSuffixes"
    const val STEMS_SUFFIXES = "library.stemsSuffixes"
    const val LENIENT_IGNORE_LEADING_TRACK_NUMBERS = "library.lenientIgnoreLeadingTrackNumbers"
    const val RESPECT_NOMEDIA = "library.respectNoMedia"
    const val IGNORE_PATTERNS = "library.ignorePatterns"
    const val MINIMUM_DURATION_FILTER_ENABLED = "library.minimumDurationFilterEnabled"
    const val MINIMUM_DURATION_SECONDS = "library.minimumDurationSeconds"
}
