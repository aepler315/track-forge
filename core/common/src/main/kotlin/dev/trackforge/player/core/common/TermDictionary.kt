package dev.trackforge.player.core.common

/**
 * §7 fuzzy layer [R7-14]: an in-memory set of folded terms (title, artist and album words) with a
 * Damerau-Levenshtein lookup. A query term of 5 to 8 characters may be 1 edit away, 9 or more
 * may be 2 away, and anything shorter never matches fuzzily.
 *
 * Terms are reference-counted, so the scanner and the tag editor can maintain the dictionary
 * incrementally: [add] the words of a new or changed song, [remove] the words it had before.
 * A term disappears when its last reference goes. All methods are thread-safe.
 */
class TermDictionary {

    data class Match(val term: String, val distance: Int)

    private val lock = Any()
    private val counts = HashMap<String, Int>()
    private val byLength = HashMap<Int, HashSet<String>>()

    val size: Int get() = synchronized(lock) { counts.size }

    fun add(terms: Iterable<String>) = synchronized(lock) {
        for (term in terms) {
            if (term.isEmpty()) continue
            val now = (counts[term] ?: 0) + 1
            counts[term] = now
            if (now == 1) byLength.getOrPut(term.length) { HashSet() }.add(term)
        }
    }

    fun remove(terms: Iterable<String>) = synchronized(lock) {
        for (term in terms) {
            val now = (counts[term] ?: continue) - 1
            if (now > 0) {
                counts[term] = now
            } else {
                counts.remove(term)
                byLength[term.length]?.let { bucket ->
                    bucket.remove(term)
                    if (bucket.isEmpty()) byLength.remove(term.length)
                }
            }
        }
    }

    fun clear() = synchronized(lock) {
        counts.clear()
        byLength.clear()
    }

    operator fun contains(term: String): Boolean = synchronized(lock) { term in counts }

    /**
     * Dictionary terms within the allowed distance of [queryTerm] (already folded), nearest
     * first, then alphabetical. An exact hit is returned with distance 0. Empty for terms
     * under [MIN_FUZZY_LENGTH] that are not in the dictionary.
     */
    fun lookup(queryTerm: String): List<Match> {
        val max = maxDistance(queryTerm.length)
        val out = ArrayList<Match>()
        synchronized(lock) {
            if (max == 0) {
                if (queryTerm in counts) out += Match(queryTerm, 0)
                return out
            }
            for (length in (queryTerm.length - max)..(queryTerm.length + max)) {
                val bucket = byLength[length] ?: continue
                for (term in bucket) {
                    val distance = boundedDamerauLevenshtein(queryTerm, term, max)
                    if (distance <= max) out += Match(term, distance)
                }
            }
        }
        out.sortWith(compareBy({ it.distance }, { it.term }))
        return out
    }

    companion object {
        const val MIN_FUZZY_LENGTH = 5
        const val TWO_EDIT_LENGTH = 9

        /** [R7-14]: ≤1 edit for terms of 5+ characters, ≤2 for 9+, none below. */
        fun maxDistance(termLength: Int): Int = when {
            termLength >= TWO_EDIT_LENGTH -> 2
            termLength >= MIN_FUZZY_LENGTH -> 1
            else -> 0
        }

        /**
         * [damerauLevenshtein] that gives up early: returns `max + 1` as soon as every cell of a
         * row is above [max]. Three rolling rows, no allocation per cell.
         */
        fun boundedDamerauLevenshtein(a: String, b: String, max: Int): Int {
            if (a == b) return 0
            if (kotlin.math.abs(a.length - b.length) > max) return max + 1
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var prev2 = IntArray(b.length + 1)
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                var rowMin = cur[0]
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    var best = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                    if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                        best = minOf(best, prev2[j - 2] + cost)
                    }
                    cur[j] = best
                    if (best < rowMin) rowMin = best
                }
                if (rowMin > max) return max + 1
                val spare = prev2
                prev2 = prev
                prev = cur
                cur = spare
            }
            return prev[b.length]
        }
    }
}
