package dev.trackforge.player.core.settings.availability

import dev.trackforge.player.core.settings.SettingAvailability

/**
 * §19 [R19-03] availability of the Search area (package M2-A4 split, BN-449).
 *
 * Owner: M2-B1 (search engine and browse data). §19.7 search toggles and the recent-searches
 * row (C1 builds the recent list UI and may flip the search.* rows here when B1's engine
 * honours them), plus the browse-data rows B1 implements: Ignore leading articles (R19.8-03
 * sort-key recompute), Default compilation display (R5-44) and Rebuild search index.
 *
 * A key stays PLANNED here until its feature lands; the owning package then deletes its line
 * (making the key available) together with the consumer test that §0.1 [R0.1-05] requires.
 * Only the owner package(s) named above edit this file, and nobody edits SettingsRegistry.kt or
 * SettingsKeys.kt for an availability change. Aggregated by `SettingsAvailability`.
 */
internal object SearchAvailability {
    private val M2 = SettingAvailability.Planned("M2")

    val overrides: Map<String, SettingAvailability> = buildMap {
        put("search.typoTolerance", M2)
        put("search.diacriticFolding", M2)
        put("search.indexFilenames", M2)
        put("search.recentSearches", M2)
        put("search.clearRecent", M2)
        put("search.liveAsYouType", M2)
        put("library.ignoreArticles", M2)
        put("library.compilationDisplay", M2)
        put("advanced.rebuildSearchIndex", M2)
    }
}
