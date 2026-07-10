package dev.trackforge.player.core.settings

import dev.trackforge.player.core.common.damerauLevenshtein

/**
 * Registry-backed settings search (§19 root: "search bar over all settings").
 * Exact/substring hits rank above fuzzy (Damerau-Levenshtein) title/keyword matches.
 */
object SettingsSearch {

    data class Hit(
        val definition: SettingDefinition,
        val rank: Int,
    )

    fun search(query: String, fuzzy: Boolean = true): List<Hit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val folded = fold(q)
        if (folded.isEmpty()) return emptyList()

        val hits = ArrayList<Hit>()
        for (def in SettingsRegistry.all) {
            val title = fold(def.title)
            val corpus = fold(def.searchCorpus)
            val rank = when {
                title == folded -> 0
                title.startsWith(folded) -> 1
                title.contains(folded) -> 2
                corpus.contains(folded) -> 3
                fuzzy && fuzzyMatch(folded, def) -> 4
                else -> continue
            }
            hits += Hit(def, rank)
        }
        return hits.sortedWith(compareBy({ it.rank }, { it.definition.section.order }, { it.definition.title }))
    }

    private fun fuzzyMatch(query: String, def: SettingDefinition): Boolean {
        val maxDist = when {
            query.length >= 9 -> 2
            query.length >= 5 -> 1
            else -> return false
        }
        val tokens = buildList {
            add(fold(def.title))
            def.keywords.forEach { add(fold(it)) }
            def.section.title.split(' ').forEach { add(fold(it)) }
        }.filter { it.isNotEmpty() }
        return tokens.any { damerauLevenshtein(query, it) <= maxDist }
    }

    private fun fold(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace("\\p{M}+".toRegex(), "")
            .lowercase()
            .replace("\\s+".toRegex(), " ")
            .trim()
}
