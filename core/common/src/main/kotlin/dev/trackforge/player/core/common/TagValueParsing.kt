package dev.trackforge.player.core.common

import java.text.Normalizer
import java.util.Locale
import kotlin.math.floor

/**
 * Scan-time tag value parsing shared by every tag reader (§5 R5-27..R5-32, §15 R15-24..R15-27).
 * Pure functions: the native reader hands over raw strings, this turns them into typed values.
 */
object TagValueParsing {

    /** Joiner of the `songs` scalar display columns over `song_tag_values` (§5 R5-28). */
    const val LIST_JOINER = "; "

    private val CONTROL = Regex("[\\p{Cc}\\uFEFF]")
    private val SPACES = Regex("\\s+")
    private val YEAR = Regex("^(\\d{4})")
    private val NUMBER_PAIR = Regex("^\\s*(\\d+)\\s*(?:/\\s*(\\d+)\\s*)?$")

    /**
     * §5 R5-30 cleanup: NFC, strip NUL/control/BOM, trim, collapse internal whitespace; empty →
     * null. NUL is a list separator (R5-28), so [values] splits on it before cleaning.
     */
    fun clean(raw: String?): String? {
        if (raw == null) return null
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return nfc.replace(CONTROL, " ").replace(SPACES, " ").trim().ifEmpty { null }
    }

    /**
     * Ordered list of a multi-valued field: repeated fields and NUL-separated values become
     * separate entries; `/`, `;` and `feat.` never split (R5-28). Blank entries are dropped;
     * exact duplicates (after cleanup) are kept once, first occurrence wins.
     */
    fun values(raw: List<String>?): List<String> {
        if (raw.isNullOrEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (entry in raw) {
            for (part in entry.split('\u0000')) clean(part)?.let(out::add)
        }
        return out.toList()
    }

    /** `'; '`-joined display string of a list, null when empty (R15-24). */
    fun join(values: List<String>): String? = values.takeIf { it.isNotEmpty() }?.joinToString(LIST_JOINER)

    /**
     * Track/disc numbers from `n`, `n/N` (numeric TRCK/TPOS only); a non-numeric or 0 value
     * becomes null (R15-27). Returns (number, total).
     */
    fun numberPair(raw: String?): Pair<Int?, Int?> {
        val text = raw?.let(::clean) ?: return null to null
        val match = NUMBER_PAIR.matchEntire(text) ?: return null to null
        val n = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
        val total = match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull()?.takeIf { it > 0 }
        return n to total
    }

    /** A standalone total field (TRACKTOTAL / TOTALTRACKS / DISCTOTAL). */
    fun positiveInt(raw: String?): Int? = raw?.let(::clean)?.toIntOrNull()?.takeIf { it > 0 }

    /** The year of a full or partial ISO-8601 release date (`2004`, `2004-05`, `2004-05-03T…`). */
    fun yearOf(date: String?): Int? {
        val text = date?.let(::clean) ?: return null
        return YEAR.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..9999 }
    }

    /** BPM (TBPM, Vorbis BPM, MP4 `tmpo`): positive number, rounded to 0.01. */
    fun bpm(raw: String?): Float? {
        val v = raw?.let(::clean)?.replace(',', '.')?.toFloatOrNull() ?: return null
        if (!v.isFinite() || v <= 0f || v > 1000f) return null
        return Math.round(v * 100f) / 100f
    }

    /**
     * §15 R15-25 rating table for Vorbis RATING / FMPS_RATING and MP4 freeform RATING: the scale
     * is inferred from the value — ≤ 1.0 fraction, ≤ 5 stars, ≤ 10 half-stars, ≤ 100 percent.
     * Returns 0–10 (0 = unrated, also for an explicit 0) or null when the value must be ignored
     * (non-numeric, negative, > 100) so the stored rating is left unchanged. Rounding is half-up.
     */
    fun ratingFromScaledValue(raw: String?): Int? {
        val text = raw?.let(::clean) ?: return null
        val v = text.replace(',', '.').toDoubleOrNull() ?: return null
        if (!v.isFinite() || v < 0.0 || v > 100.0) return null
        val r = when {
            v == 0.0 -> 0.0
            v <= 1.0 -> v * 10.0
            v <= 5.0 -> v * 2.0
            v <= 10.0 -> v
            else -> v / 10.0
        }
        return floor(r + 0.5).toInt().coerceIn(0, 10)
    }

    /** Case-insensitive key for the upper-cased tag maps. */
    fun key(name: String): String = name.uppercase(Locale.ROOT)
}
