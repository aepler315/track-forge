package dev.trackforge.player.core.common

/**
 * Resolves a linear-ready ReplayGain application (§8.8).
 *
 * Modes: off / track / album / smart (album when album gain exists, else track).
 * R128 tags are used as a fallback when classic RG is absent and [r128Enabled].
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

    fun resolve(
        mode: Mode,
        trackGainDb: Float?,
        trackPeak: Float?,
        albumGainDb: Float?,
        albumPeak: Float?,
        r128TrackGainDb: Float? = null,
        r128AlbumGainDb: Float? = null,
        r128Enabled: Boolean = true,
    ): Result {
        if (mode == Mode.Off) {
            return Result(gainDb = 0f, peak = null, hasData = false)
        }

        fun pick(track: Boolean): Pair<Float?, Float?> {
            val gClassic = if (track) trackGainDb else albumGainDb
            val pClassic = if (track) trackPeak else albumPeak
            if (gClassic != null) return gClassic to pClassic
            if (r128Enabled) {
                val gR = if (track) r128TrackGainDb else r128AlbumGainDb
                if (gR != null) return gR to pClassic
            }
            return null to null
        }

        val useTrack = when (mode) {
            Mode.Track -> true
            Mode.Album -> false
            Mode.Smart -> albumGainDb == null && (r128AlbumGainDb == null || !r128Enabled)
            Mode.Off -> true
        }

        val (gain, peak) = pick(useTrack)
        // Smart with no album: already track. Album mode with missing album: fall back to track.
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
