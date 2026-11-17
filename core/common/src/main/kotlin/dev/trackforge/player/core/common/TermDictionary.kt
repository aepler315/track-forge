package dev.trackforge.player.core.common

/**
 * §7 fuzzy layer ([R7-14]): an in-memory term set (folded tokens of titles, artists and albums)
 * looked up by Damerau-Levenshtein ([damerauLevenshtein], optimal string alignment) distance:
 * at most 1 edit for query terms of 5 or more characters, at most 2 for 9 or more, and no fuzzy
 * match for shorter terms. Whether fuzzy results are used at all (fewer than 10 exact song hits,
 * Typo tolerance on, always ranked below every exact tier) is the caller's rule. BN-435.
 *
 * Immutable once built; safe to share across threads. Terms are bucketed by length so a lookup
 * only measures terms within the allowed length difference.
 */
class TermDictionary private constructor(private val byLength: Map<Int, List<String>>) {

    val size: Int = byLength.values.sumOf { it.size }

    operator fun contains(term: String): Boolean {
        val folded = SearchText.fold(term)
        return byLength[folded.length]?.contains(folded) == true
    }

    /**
     * Terms within the allowed distance of [queryTerm] (folded first; a multi-word input uses its
     * first token), nearest first, then alphabetical. An exact hit is distance 0. Empty when the
     * term is shorter than [MIN_FUZZY_LENGTH] and not in the dictionary.
     */
    fun lookup(queryTerm: String, limit: Int = Int.MAX_VALUE): List<Match> {
        val term = SearchText.fold(queryTerm).substringBefore(' ')
        if (term.isEmpty()) return emptyList()
        val max = maxDistance(term.length)
        val out = ArrayList<Match>()
        for (len in (term.length - max)..(term.length + max)) {
            val bucket = byLength[len] ?: continue
            for (candidate in bucket) {
                val d = if (candidate == term) 0 else if (max == 0) continue else damerauLevenshtein(term, candidate)
                if (d <= max) out += Match(candidate, d)
            }
        }
        out.sortWith(compareBy<Match>({ it.distance }, { it.term }))
        return if (out.size > limit) out.subList(0, limit) else out
    }

    data class Match(val term: String, val distance: Int)

    companion object {
        const val MIN_FUZZY_LENGTH = 5
        const val TWO_EDIT_LENGTH = 9

        /** R7-14 allowance for a folded query term of [length] characters. */
        fun maxDistance(length: Int): Int = when {
            length >= TWO_EDIT_LENGTH -> 2
            length >= MIN_FUZZY_LENGTH -> 1
            else -> 0
        }

        /** Builds from raw field values; each is folded and split into tokens. */
        fun build(values: Iterable<String?>): TermDictionary {
            val terms = HashSet<String>()
            for (value in values) {
                if (value.isNullOrEmpty()) continue
                terms += SearchText.tokens(value)
            }
            return TermDictionary(terms.groupBy { it.length }.mapValues { (_, v) -> v.sorted() })
        }

        val EMPTY: TermDictionary = TermDictionary(emptyMap())
    }
}
