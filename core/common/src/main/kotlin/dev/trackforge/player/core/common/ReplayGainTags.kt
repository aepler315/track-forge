package dev.trackforge.player.core.common

/**
 * §5 R5-11 / §8.8 / §21.3 RG/R128 parsing suite: turns raw tag strings into numbers.
 *
 * - `REPLAYGAIN_*_GAIN`: `"-6.54 dB"`, `"+3.20dB"`, `"-6.54"` (unit optional, any case, extra
 *   whitespace, decimal comma tolerated) → dB, rejected outside ±60 dB.
 * - `REPLAYGAIN_*_PEAK`: linear sample peak, `"0.988547"` → must be finite and > 0 (> 1 is legal
 *   for inter-sample / float sources), rejected above 100.
 * - `R128_*_GAIN`: Opus/Vorbis Q7.8 signed integer relative to −23 LUFS → dB = value / 256.
 *   [r128ToReplayGainDb] adds the +5 dB that moves it to the RG 2.0 −18 LUFS reference (A-046).
 *   That conversion happens exactly once, in [ReplayGain.resolve].
 */
object ReplayGainTags {

    const val TRACK_GAIN = "REPLAYGAIN_TRACK_GAIN"
    const val TRACK_PEAK = "REPLAYGAIN_TRACK_PEAK"
    const val ALBUM_GAIN = "REPLAYGAIN_ALBUM_GAIN"
    const val ALBUM_PEAK = "REPLAYGAIN_ALBUM_PEAK"
    const val R128_TRACK_GAIN = "R128_TRACK_GAIN"
    const val R128_ALBUM_GAIN = "R128_ALBUM_GAIN"

    /** R128 reference (−23 LUFS) → RG 2.0 reference (−18 LUFS). */
    const val R128_TO_RG_OFFSET_DB = 5.0f

    private const val MAX_ABS_GAIN_DB = 60f
    private const val MAX_PEAK = 100f
    private val GAIN = Regex("""^([+-]?\d+(?:[.,]\d*)?|[+-]?[.,]\d+)\s*(?:db)?$""", RegexOption.IGNORE_CASE)
    private val PEAK = Regex("""^\+?(\d+(?:[.,]\d*)?|[.,]\d+)$""")
    private val INT = Regex("""^[+-]?\d+$""")

    data class Values(
        val trackGainDb: Float? = null,
        val trackPeak: Float? = null,
        val albumGainDb: Float? = null,
        val albumPeak: Float? = null,
        /** R128 track gain in dB relative to −23 LUFS (value / 256, not yet +5). */
        val r128TrackGainDb: Float? = null,
        val r128AlbumGainDb: Float? = null,
    )

    /** A ReplayGain gain string → dB, or null when absent/garbage/out of range. */
    fun parseGain(raw: String?): Float? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = GAIN.matchEntire(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toFloatOrNull() ?: return null
        if (!value.isFinite() || kotlin.math.abs(value) > MAX_ABS_GAIN_DB) return null
        return value
    }

    /** A ReplayGain peak string → linear peak (> 0), or null. */
    fun parsePeak(raw: String?): Float? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = PEAK.matchEntire(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toFloatOrNull() ?: return null
        if (!value.isFinite() || value <= 0f || value > MAX_PEAK) return null
        return value
    }

    /** An R128 Q7.8 integer string → dB relative to −23 LUFS (value / 256), or null. */
    fun parseR128(raw: String?): Float? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!INT.matches(text)) return null
        val value = text.toIntOrNull() ?: return null
        if (value !in Short.MIN_VALUE..Short.MAX_VALUE) return null
        return value / 256f
    }

    /** R128 dB (−23 LUFS reference) → RG-equivalent dB (−18 LUFS): value/256 + 5.0 (§8.8). */
    fun r128ToReplayGainDb(r128Db: Float): Float = r128Db + R128_TO_RG_OFFSET_DB

    /**
     * Reads every RG/R128 field from upper-cased tag keys → first value. Containers differ only
     * in how the key reaches the map (ID3 TXXX description, Vorbis/Opus/FLAC comment, APEv2
     * item, MP4 `----:com.apple.iTunes:` freeform name); the reader upper-cases all of them.
     */
    fun fromTags(first: (String) -> String?): Values = Values(
        trackGainDb = parseGain(first(TRACK_GAIN)),
        trackPeak = parsePeak(first(TRACK_PEAK)),
        albumGainDb = parseGain(first(ALBUM_GAIN)),
        albumPeak = parsePeak(first(ALBUM_PEAK)),
        r128TrackGainDb = parseR128(first(R128_TRACK_GAIN)),
        r128AlbumGainDb = parseR128(first(R128_ALBUM_GAIN)),
    )
}
