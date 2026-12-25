package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.ReplayGainTags

/**
 * Tags read from one audio file during a scan (§5 "tag extraction" stage).
 *
 * The scalar list fields ([artist], [albumArtist], [genre], [composer]) are the `'; '`-joined
 * display strings of the ordered lists ([artists] …), which feed `song_tag_values` (§5 R5-28).
 * Every field added after the interim MediaMetadataRetriever extractor is defaulted, so a
 * reader that cannot supply it (the MMR fallback) simply leaves it empty.
 */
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
    /** Ordered multi-values (TagLib PropertyMap; single-element from scalar readers). */
    val artists: List<String> = listOfNotNull(artist),
    val albumArtists: List<String> = listOfNotNull(albumArtist),
    val genres: List<String> = listOfNotNull(genre),
    val composers: List<String> = listOfNotNull(composer),
    val discTotal: Int? = null,
    /** Full or partial ISO-8601 release date as tagged; [year] is derived from it (R15-27). */
    val releaseDate: String? = null,
    /** Bits per sample for PCM/lossless sources (FLAC, ALAC, WAV, AIFF, WavPack, APE, DSD = 1). */
    val bitDepth: Int? = null,
    /** REPLAYGAIN_* and R128_* (R128 still on its −23 LUFS reference; see [ReplayGainTags]). */
    val replayGain: ReplayGainTags.Values = ReplayGainTags.Values(),
    /**
     * §15 R15-25 tag rating on 0–10: 0 = unrated (absent or 0), null = no rating information
     * from this reader or an ignored value — the stored rating is then left unchanged.
     */
    val rating: Int? = null,
    val titleSort: String? = null,
    val artistSort: String? = null,
    val albumArtistSort: String? = null,
    val albumSort: String? = null,
    val bpm: Float? = null,
    val mbRecordingId: String? = null,
    val mbTrackId: String? = null,
    val mbReleaseId: String? = null,
    val mbReleaseGroupId: String? = null,
    val mbArtistId: String? = null,
    val discogsReleaseId: String? = null,
    /** §5 R5-34 embedded cue sheet (FLAC CUESHEET block and/or a CUESHEET tag). */
    val embeddedCue: EmbeddedCue? = null,
)

/**
 * An embedded cue sheet as read from the file: the FLAC CUESHEET metadata block's audio tracks
 * (exact sample-derived starts, no titles) and/or the text of a Vorbis/APE `CUESHEET` field.
 */
data class EmbeddedCue(
    /** (TRACK number, start ms) from the FLAC CUESHEET block, sorted by start. */
    val blockTracks: List<Pair<Int, Long>> = emptyList(),
    /** Text of the `CUESHEET` tag field, when present. */
    val text: String? = null,
) {
    val isEmpty: Boolean get() = blockTracks.isEmpty() && text.isNullOrBlank()
}

interface TagExtractor {
    /** Returns null when the file can't be opened/decoded rather than throwing — scans should skip, not abort. */
    suspend fun extract(docUri: String): ExtractedTags?

    /**
     * [extract] for the scanner. A remote source throws [TreeQueryException] when its server went
     * away, so the scan leaves the root alone instead of storing rows without tags (BN-460).
     */
    suspend fun extractForScan(docUri: String): ExtractedTags? = extract(docUri)

    /**
     * What the listing of a remote source says about a file, without opening it (BN-468). Null for
     * local files, which are quick to read.
     */
    suspend fun extractListed(docUri: String): ExtractedTags? = null

    /**
     * [extractForScan] for an instrumental or stem file, of which the scan keeps little more than
     * the duration. A remote source answers from its listing instead of opening the file (BN-462).
     */
    suspend fun extractForVariantScan(docUri: String): ExtractedTags? = extractForScan(docUri)
}
