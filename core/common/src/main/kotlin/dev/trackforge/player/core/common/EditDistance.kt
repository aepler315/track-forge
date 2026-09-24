package dev.trackforge.player.core.common

/**
 * Optimal string alignment distance (Damerau-Levenshtein restricted to a single transposition of
 * adjacent characters, no substring may be transposed twice). Used by §7's fuzzy search fallback
 * to catch typos that the FTS prefix index misses entirely — e.g. a swapped letter early in a
 * word breaks every remaining prefix match, but the edit distance stays low.
 */
fun damerauLevenshtein(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length

    val rows = a.length + 1
    val cols = b.length + 1
    val d = Array(rows) { IntArray(cols) }
    for (i in 0 until rows) d[i][0] = i
    for (j in 0 until cols) d[0][j] = j

    for (i in 1 until rows) {
        for (j in 1 until cols) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            var best = minOf(
                d[i - 1][j] + 1,
                d[i][j - 1] + 1,
                d[i - 1][j - 1] + cost,
            )
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                best = minOf(best, d[i - 2][j - 2] + cost)
            }
            d[i][j] = best
        }
    }
    return d[rows - 1][cols - 1]
}
