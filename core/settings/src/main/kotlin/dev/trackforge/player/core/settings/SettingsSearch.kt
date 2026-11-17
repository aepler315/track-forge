package dev.trackforge.player.core.settings

import dev.trackforge.player.core.common.SearchText
import dev.trackforge.player.core.common.SearchTiers
import dev.trackforge.player.core.common.TermDictionary
import dev.trackforge.player.core.common.damerauLevenshtein

/**
 * Registry-backed settings search (§7 [R7-17], §19 root): reuses [SearchText.fold] ([R7-03]) and
 * the §7 tier rules ([SearchTiers], [R7-11]) over the settings registry, with the title as the
 * "title" and the keywords (plus section, summary and option labels) as the other fields. Fuzzy
 * matching is always on for settings, independent of Typo tolerance (R19-05). BN-441.
 *
 * Ranks (lower is better):
 * 0. tier 1: folded title equals the folded query;
 * 1. tier 2: title starts with the query (character prefix);
 * 2. tier 3: the query tokens are a contiguous word run of the title, last token may be a prefix;
 * 3. every query token is a whole word or word prefix of the title, in any order;
 * 4. every query token is a whole word or word prefix somewhere in the corpus
 *    (title, section, keywords, summary, option labels);
 * 5. fuzzy: every query token is a word prefix in the corpus or within the §7 R7-14 edit allowance
 *    ([TermDictionary.maxDistance]: 1 at 5+ chars, 2 at 9+) of a corpus word.
 */
object SettingsSearch {

    data class Hit(
        val definition: SettingDefinition,
        val rank: Int,
    )

    const val RANK_EXACT = 0
    const val RANK_PREFIX = 1
    const val RANK_TITLE_RUN = 2
    const val RANK_TITLE_WORDS = 3
    const val RANK_CORPUS = 4
    const val RANK_FUZZY = 5

    fun search(query: String): List<Hit> {
        val q = SearchTiers.Query(query)
        if (q.isEmpty) return emptyList()

        val hits = ArrayList<Hit>()
        for (def in SettingsRegistry.all) {
            val titleTokens = SearchText.tokens(def.title)
            val rank = when (SearchTiers.classifyName(q, def.title)) {
                SearchTiers.TIER_TITLE_EXACT -> RANK_EXACT
                SearchTiers.TIER_TITLE_PREFIX -> RANK_PREFIX
                SearchTiers.TIER_TITLE_WORDS -> RANK_TITLE_RUN
                else -> {
                    val corpus = corpusTokens(def)
                    when {
                        q.tokens.all { matchesWord(it, titleTokens) } -> RANK_TITLE_WORDS
                        q.tokens.all { matchesWord(it, corpus) } -> RANK_CORPUS
                        q.tokens.all { fuzzyToken(it, corpus) } -> RANK_FUZZY
                        else -> continue
                    }
                }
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
        words.any { it.startsWith(token) }

    private fun fuzzyToken(token: String, words: List<String>): Boolean {
        if (matchesWord(token, words)) return true
        val maxDist = TermDictionary.maxDistance(token.length)
        if (maxDist == 0) return false
        return words.any { word ->
            kotlin.math.abs(word.length - token.length) <= maxDist && damerauLevenshtein(token, word) <= maxDist
        }
    }
}
