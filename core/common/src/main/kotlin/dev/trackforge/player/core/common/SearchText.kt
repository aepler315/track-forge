package dev.trackforge.player.core.common

import java.text.Normalizer
import java.util.Locale

/**
 * Shared search text normalization (§7 [R7-03], BN-001, BN-430): one fold and one tokenizer for
 * the FTS index, the query, tier ranking, result grouping and settings search ([R7-17]), so all of
 * them agree on what a "word" is.
 *
 * [fold] is, in order:
 * 1. Unicode NFKD (compatibility decomposition: `ﬁ` → `fi`, full-width digits → ASCII);
 * 2. combining marks stripped (`Beyoncé` → `beyonce`);
 * 3. casefold (full case folding, not just `lowercase()`: `Straße` → `strasse`, `ΣΊΣΥΦΟΣ` and
 *    `σίσυφος` fold alike);
 * 4. every character that is not a letter or digit becomes a space (`The Black!` → `the black`,
 *    `AC/DC` → `ac dc`, `bootleg.flac` → `bootleg flac`);
 * 5. whitespace runs collapsed to one space, then trimmed.
 *
 * So `fold(x).split(' ')` equals [tokens] for any non-blank `x`.
 */
object SearchText {
    private val marks = Regex("\\p{M}+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    fun fold(text: String): String {
        if (text.isEmpty()) return ""
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, "")
        // uppercase→lowercase approximates Unicode full case folding (ß → SS → ss, final sigma).
        // A second NFKD + mark strip catches marks re-introduced by case mapping (e.g. İ → i̇).
        val folded = Normalizer.normalize(decomposed.uppercase(Locale.ROOT).lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace(marks, "")
        return folded.replace(separators, " ").trim()
    }

    fun tokens(text: String): List<String> {
        val folded = fold(text)
        return if (folded.isEmpty()) emptyList() else folded.split(' ')
    }
}
