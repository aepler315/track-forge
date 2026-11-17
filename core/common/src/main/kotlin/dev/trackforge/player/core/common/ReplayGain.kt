package dev.trackforge.player.core.common

/**
 * Resolves a linear-ready ReplayGain application (§8.8).
 *
 * Modes: off / track / album / smart (album gain in an album context, else track; §8.8).
 * R128 tags are converted to the RG reference and preferred for Opus when [r128Enabled].
 * Peak is returned for clip protection (null/≤0 = unknown).
 */
object ReplayGain {

    enum class Mode { Off, Track, Album, Smart }

    data class Result(
        /** Gain to apply in dB (before preamp). 0 when off / no data. */
        val gainDb: Float,
        /** Linear peak for clip protection; null if unknown. */
        val peak: Float?,
        /** True when a real gain tag was used (vs silence / no-RG preamp path). */
        val hasData: Boolean,
    )

    fun parseMode(raw: String?): Mode = when (raw?.lowercase()) {
        "off" -> Mode.Off
        "track" -> Mode.Track
        "album" -> Mode.Album
        else -> Mode.Smart
    }

    /**
     * [r128TrackGainDb]/[r128AlbumGainDb] are R128 tag values in dB relative to −23 LUFS
     * (Q7.8 / 256, as stored in `songs.r128*Gain`); they are moved to the RG 2.0 reference
     * here (+5 dB, [ReplayGainTags.r128ToReplayGainDb]) — the only place that conversion happens.
     *
     * Precedence (§8.8 R8.8-03): with R128 support on, R128 wins for Opus ([isOpus]);
     * otherwise REPLAYGAIN_* wins and R128 only fills a missing REPLAYGAIN gain (BN-085).
     *
     * Smart (§8.8 R8.8-01): [albumContext] true → album gain (track gain when the album gain is
     * missing); false → track gain. Null = context unknown: album gain when present (legacy).
     */
    fun resolve(
        mode: Mode,
        trackGainDb: Float?,
        trackPeak: Float?,
        albumGainDb: Float?,
        albumPeak: Float?,
        r128TrackGainDb: Float? = null,
        r128AlbumGainDb: Float? = null,
        r128Enabled: Boolean = true,
        isOpus: Boolean = false,
        albumContext: Boolean? = null,
    ): Result {
        if (mode == Mode.Off) {
            return Result(gainDb = 0f, peak = null, hasData = false)
        }

        fun pick(track: Boolean): Pair<Float?, Float?> {
            val gClassic = if (track) trackGainDb else albumGainDb
            val pClassic = if (track) trackPeak else albumPeak
            val gR128 = (if (track) r128TrackGainDb else r128AlbumGainDb)
                ?.takeIf { r128Enabled }
                ?.let(ReplayGainTags::r128ToReplayGainDb)
            // R128 carries no peak; the REPLAYGAIN peak (when present) still bounds the gain.
            if (isOpus && gR128 != null) return gR128 to pClassic
            if (gClassic != null) return gClassic to pClassic
            if (gR128 != null) return gR128 to pClassic
            return null to null
        }

        val hasAlbumGain = albumGainDb != null || (r128Enabled && r128AlbumGainDb != null)
        val useTrack = when (mode) {
            Mode.Track -> true
            Mode.Album -> false
            Mode.Smart -> when (albumContext) {
                true -> false
                false -> true
                null -> !hasAlbumGain
            }
            Mode.Off -> true
        }

        val (gain, peak) = pick(useTrack)
        // Album (or Smart in an album context) with no album gain: fall back to track.
        val (g2, p2) = if (gain == null && !useTrack) pick(track = true) else gain to peak

        return if (g2 == null) {
            Result(gainDb = 0f, peak = p2, hasData = false)
        } else {
            Result(gainDb = g2, peak = p2, hasData = true)
        }
    }

    /**
     * Preamp selection: [rgPreampDb] when [hasData], else [noRgPreampDb] (§19.4).
     */
    fun preampDb(hasData: Boolean, rgPreampDb: Float, noRgPreampDb: Float): Float =
        if (hasData) rgPreampDb else noRgPreampDb
}
