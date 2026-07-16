package dev.trackforge.player.core.model

import kotlinx.serialization.Serializable

/**
 * Portable stem silence audit log written under each STEMS root at
 * `.trackforge/stem-silence.json` (§6 library hygiene).
 */
@Serializable
data class StemSilenceLog(
    val format: String = FORMAT,
    val version: Int = VERSION,
    /** Threshold used for the last full scan (dBFS). */
    val thresholdDb: Float = -50f,
    /** Max silence considered at each end (ms) for the last scan. */
    val maxTrimMsPerEnd: Long = 30_000L,
    val updatedAtEpochMs: Long = 0L,
    val entries: List<StemSilenceEntry> = emptyList(),
) {
    val totalEstimatedSavingsBytes: Long
        get() = entries.sumOf { it.estimatedSavingsBytes }

    companion object {
        const val FORMAT = "trackforge.stem-silence"
        const val VERSION = 1
        const val REL_PATH_JSON = ".trackforge/stem-silence.json"
        const val REL_PATH_MD = ".trackforge/stem-silence.md"
    }
}

@Serializable
data class StemSilenceEntry(
    /** Path relative to the STEMS root, e.g. `Big Star/#1 Record/In The Street/piano.flac`. */
    val relPath: String,
    val docUri: String = "",
    val fileSizeBytes: Long = 0L,
    val durationMs: Long = 0L,
    val leadSilenceMs: Long = 0L,
    val trailSilenceMs: Long = 0L,
    /** duration − lead − trail (clamped). */
    val activeMs: Long = 0L,
    /**
     * Rough reclaimable size if silence were trimmed proportionally to duration
     * (codec overhead ignored — advisory only).
     */
    val estimatedSavingsBytes: Long = 0L,
    /** candidate | ignored | trimmed */
    val status: String = "candidate",
    val notes: String? = null,
)
