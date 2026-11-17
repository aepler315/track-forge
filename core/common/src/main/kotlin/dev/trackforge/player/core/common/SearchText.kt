package dev.trackforge.player.core.common

import java.text.Normalizer

/**
 * Shared search text normalization (§7 Index; BN-001): one fold + tokenizer for library
 * search and settings search, so both agree on what a "word" is.
 *
 * - [fold]: NFKD compatibility decomposition, combining marks removed, lower-cased
 *   (`Beyoncé` → `beyonce`, `ﬁ` → `fi`, full-width digits → ASCII).
 * - [tokens]: folded text split on every run of non-letter/non-digit characters.
 */
object SearchText {
    private val marks = Regex("\\p{M}+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD)
            .replace(marks, "")
            .lowercase()

    fun tokens(text: String): List<String> =
        fold(text).split(separators).filter { it.isNotEmpty() }
}
