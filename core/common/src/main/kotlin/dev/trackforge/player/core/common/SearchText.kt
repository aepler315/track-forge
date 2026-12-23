package dev.trackforge.player.core.common

import java.text.Normalizer
import java.util.Locale

/**
 * Shared search text normalization (§7 Index [R7-03]; BN-001, BN-430): one fold and one
 * tokenizer for the library index, queries, ranking, grouping and settings search [R7-17], so
 * all of them agree on what a "word" is.
 *
 * [fold] runs, in order: NFKD compatibility decomposition, combining marks removed, casefold,
 * punctuation to a space, whitespace collapsed, trimmed. So `Beyoncé` → `beyonce`, `ﬁ` → `fi`,
 * full-width digits → ASCII, `The Black!` → `the black`, `AC/DC` → `ac dc`.
 *
 * Symbols (currency, maths, modifier and other symbols) are kept by [fold], since the plan
 * names punctuation only, and `C++` should stay distinct from `C` for tier 1. [tokens] still
 * splits on every run of non-letter, non-digit characters, which is what the FTS `unicode61`
 * tokenizer does.
 */
object SearchText {
    private val marks = Regex("\\p{M}+")
    private val punctuationOrSpace = Regex("[\\p{P}\\p{Z}\\p{C}]+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    /** [R7-03] fold. Identical for index, query, ranking and grouping. */
    fun fold(text: String): String = fold(text, stripMarks = true)

    /**
     * [fold] with the mark-stripping step optional. `stripMarks = false` is the "casefolded but
     * not mark-stripped" form that [R7-04] uses for the post-filter while Diacritic folding
     * (§19.7) is off. Compatibility characters are still decomposed and the result is recomposed
     * (NFKC), so `é` typed as one code point or as `e` + U+0301 compares equal.
     */
    fun fold(text: String, stripMarks: Boolean): String {
        if (text.isEmpty()) return text
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val base = if (stripMarks) decomposed.replace(marks, "") else decomposed
        val folded = casefold(base)
        val recomposed = if (stripMarks) folded else Normalizer.normalize(folded, Normalizer.Form.NFKC)
        return recomposed.replace(punctuationOrSpace, " ").trim()
    }

    /** Folded text split on every run of non-letter/non-digit characters. */
    fun tokens(text: String): List<String> = tokens(text, stripMarks = true)

    fun tokens(text: String, stripMarks: Boolean): List<String> =
        fold(text, stripMarks).split(separators).filter { it.isNotEmpty() }

    /**
     * Locale-independent casefold: upper then lower maps `ß` → `ss` and dotless `ı` → `i`, and
     * the final-sigma form `ς` is unified with `σ` (Java lower-cases a word-final Σ to ς).
     */
    private fun casefold(text: String): String =
        text.uppercase(Locale.ROOT).lowercase(Locale.ROOT).replace('ς', 'σ')
}
