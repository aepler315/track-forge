package dev.trackforge.player.core.data.scan

/** Tags read from one audio file during a scan (§5 "tag extraction" stage). */
data class ExtractedTags(
    val title: String?,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val trackNo: Int?,
    val trackTotal: Int?,
    val discNo: Int?,
    val year: Int?,
    val genre: String?,
    val composer: String?,
    val comment: String?,
    val durationMs: Long,
    val codec: String?,
    val sampleRate: Int?,
    val bitrate: Int?,
    val channels: Int?,
    /** §15: true when the file has an embedded picture (APIC / METADATA_BLOCK_PICTURE / covr). */
    val hasEmbeddedArt: Boolean = false,
    /** Embedded unsynced lyrics (USLT / LYRICS). Null when the tag is absent. */
    val lyrics: String? = null,
)

interface TagExtractor {
    /** Returns null when the file can't be opened/decoded rather than throwing — scans should skip, not abort. */
    suspend fun extract(docUri: String): ExtractedTags?
}
