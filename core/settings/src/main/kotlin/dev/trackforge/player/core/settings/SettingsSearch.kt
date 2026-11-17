package dev.trackforge.player.core.settings

import dev.trackforge.player.core.common.SearchText
import dev.trackforge.player.core.common.damerauLevenshtein

/**
 * Registry-backed settings search (§19 root, §7 "Settings search reuses the same tokenizer over
 * the settings registry (title + keywords), fuzzy on"). Uses the shared [SearchText] fold and
 * tokenizer. Fuzzy matching is always on for settings (R19-05).
 *
 * Ranks (lower is better):
 * 0. folded title equals the folded query;
 * 1. title starts with the query;
 * 2. every query token is a whole word or word prefix of the title;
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
        val folded = queryTokens.joinToString(" ")

        val hits = ArrayList<Hit>()
        for (def in SettingsRegistry.all) {
            val titleTokens = SearchText.tokens(def.title)
            val title = titleTokens.joinToString(" ")
            val corpus = corpusTokens(def)
            val rank = when {
                title == folded -> 0
                title.startsWith(folded) -> 1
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
        val maxDist = when {
            token.length >= 9 -> 2
            token.length >= 5 -> 1
            else -> return false
        }
        return words.any { word ->
            kotlin.math.abs(word.length - token.length) <= maxDist && damerauLevenshtein(token, word) <= maxDist
        }
    }
}
