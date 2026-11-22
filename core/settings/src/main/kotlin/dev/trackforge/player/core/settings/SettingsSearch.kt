package dev.trackforge.player.core.settings

import dev.trackforge.player.core.common.SearchText
import dev.trackforge.player.core.common.SearchTiers
import dev.trackforge.player.core.common.TermDictionary
import dev.trackforge.player.core.common.damerauLevenshtein

/**
 * Registry-backed settings search (§19 root, §7 "Settings search reuses the same tokenizer over
 * the settings registry (title + keywords), fuzzy on"). [R7-17]: the title ranks come from the
 * library's own [SearchTiers] rules on [SearchText.fold] output, and the fuzzy thresholds from
 * [TermDictionary.maxDistance]. Fuzzy matching is always on for settings (R19-05), independent
 * of Typo tolerance.
 *
 * Ranks (lower is better):
 * 0. §7 tier 1: folded title equals the folded query;
 * 1. §7 tier 2: title starts with the query;
 * 2. §7 tier 3 (the query is a contiguous word run in the title, last word may be a prefix),
 *    or every query token is a whole word or word prefix of the title in any order;
 * 3. every query token is a whole word or word prefix somewhere in the corpus
 *    (title, section, keywords, summary, option labels);
 * 4. fuzzy: every query token of 5+ chars is within Damerau-Levenshtein 1 (2 at 9+) of a corpus
 *    word, and every shorter token is a word prefix.
 */
object SettingsSearch {

    data class Hit(
        val definition: SettingDefinition,
        val rank: Int,
    )

    fun search(query: String): List<Hit> {
        val queryTokens = SearchText.tokens(query)
        if (queryTokens.isEmpty()) return emptyList()
        val tierQuery = SearchTiers.query(query)

        val hits = ArrayList<Hit>()
        for (def in SettingsRegistry.all) {
            val titleTokens = SearchText.tokens(def.title)
            val corpus = corpusTokens(def)
            val rank = when (SearchTiers.titleTier(tierQuery, def.title)) {
                SearchTiers.TITLE_EXACT -> 0
                SearchTiers.TITLE_PREFIX -> 1
                SearchTiers.TITLE_WORDS -> 2
                else -> null
            } ?: when {
                queryTokens.all { matchesWord(it, titleTokens) } -> 2
                queryTokens.all { matchesWord(it, corpus) } -> 3
                queryTokens.all { fuzzyToken(it, corpus) } -> 4
                else -> continue
            }
            hits += Hit(def, rank)
        }
        return hits.sortedWith(compareBy({ it.rank }, { it.definition.section.order }, { it.definition.title }))
    }

    private fun corpusTokens(def: SettingDefinition): List<String> = buildList {
        addAll(SearchText.tokens(def.title))
        addAll(SearchText.tokens(def.section.title))
        def.keywords.forEach { addAll(SearchText.tokens(it)) }
        def.summary?.let { addAll(SearchText.tokens(it)) }
        def.options.forEach { addAll(SearchText.tokens(it.label)) }
    }.distinct()

    private fun matchesWord(token: String, words: List<String>): Boolean =
        words.any { it == token || it.startsWith(token) }

    private fun fuzzyToken(token: String, words: List<String>): Boolean {
        if (matchesWord(token, words)) return true
        val maxDist = TermDictionary.maxDistance(token.length)
        if (maxDist == 0) return false
        return words.any { word ->
            kotlin.math.abs(word.length - token.length) <= maxDist && damerauLevenshtein(token, word) <= maxDist
        }
    }
}
