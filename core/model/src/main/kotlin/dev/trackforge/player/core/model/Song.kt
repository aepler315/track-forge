package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A canonical song (§4). Variants and stems attach to this row; they are never browsed/searched directly. */
@Entity(
    tableName = "songs",
    indices = [
        Index(value = ["rootId", "relPath", "cueTrackNo"], unique = true),
        Index("docUri"),
        Index("normKey"),
        Index("folderId"),
        Index("cueSourceSongId"),
        // §18.10 [R18.10-02]: every §18.1 sort option has a backing index (v13).
        Index("titleSortKey"),
        Index("artistSortKey"),
        Index("albumArtistSortKey"),
        Index("albumSortKey"),
        // §7 [R7-12]: tiers 1-2 served by the folded-title column.
        Index("titleNorm"),
        Index("artKey"),
        Index("addedAt"),
        Index("durationMs"),
        Index("year"),
        Index("rating"),
    ],
)
data class Song(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    /** §6 matching key; identical normKey across main/instrumental/stems roots is what links variants to this song. */
    val normKey: String,
    val fileName: String,
    val docUri: String,
    val title: String?,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val trackNo: Int? = null,
    val trackTotal: Int? = null,
    val discNo: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val composer: String? = null,
    val comment: String? = null,
    val durationMs: Long = 0,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val bitrate: Int? = null,
    val channels: Int? = null,
    val rgTrackGain: Float? = null,
    val rgTrackPeak: Float? = null,
    val rgAlbumGain: Float? = null,
    val rgAlbumPeak: Float? = null,
    val r128TrackGain: Float? = null,
    val r128AlbumGain: Float? = null,
    val isCueChild: Boolean = false,
    /**
     * True when this row is the full FILE referenced by a cue sheet and "hide cue source"
     * is on (§5/§19.1) — excluded from browse/search while cue children remain visible.
     */
    val isCueSource: Boolean = false,
    val cueSourceSongId: Long? = null,
    val cueStartMs: Long? = null,
    val cueEndMs: Long? = null,
    /**
     * §15 art: null = not resolved; `none` = resolved empty; `embedded:<uri>` / folder URI /
     * `user:<uri>` per the ArtSource precedence encoding.
     */
    val artSource: String? = null,
    /** 0-10 half-stars. */
    val rating: Int = 0,
    val favorite: Boolean = false,
    val addedAt: Long = 0,
    val fileMtime: Long = 0,
    val fileSize: Long = 0,
    /** Set when a rescan can no longer find the backing file; row is kept for stats/history continuity. */
    val missing: Boolean = false,
    /**
     * §4 [R4-01] portable identity: the owning root. Together with [relPath] and [cueTrackNo]
     * this is UNIQUE; [docUri] is only a re-derivable cache. Null = identity not resolved yet
     * (rows the v9→v10 backfill could not place); SQLite treats NULLs as distinct, so such rows
     * never collide.
     */
    val rootId: Long? = null,
    /** Root-relative path of the backing file: original case, Unicode NFC, `/`-separated. */
    val relPath: String? = null,
    /** 0 = not a cue child; else the cue TRACK number within the source at [relPath]. */
    val cueTrackNo: Int = 0,
    /**
     * §5 [R5-19]: dropped by a scanner rule (ignore glob, `.nomedia`, minimum duration). Hidden
     * everywhere like a missing song, but absent from Library Health; user data kept; cleared
     * when the rule stops matching. An excluded row is never also [missing].
     */
    val excluded: Boolean = false,
    /** §5 [R5-31]: scans change [rating] only while this is [RatingSource.TAG]. */
    val ratingSource: RatingSource = RatingSource.TAG,
    /** Epoch ms of the last in-app rating edit; null = never edited in-app. */
    val ratingUpdatedAt: Long? = null,
    /**
     * §4 `songs.tagBpm` / §11 [R11-28]: the scanned BPM tag (TBPM / Vorbis BPM / MP4 `tmpo`),
     * null when absent. Seeds `practice_state.bpm` while that is unset; tap tempo overrides it.
     */
    val tagBpm: Float? = null,
    /*
     * ---- v13 columns (plan v1.1 §4 `songs`; Migration12To13, ALTER TABLE ADD COLUMN only). ----
     * Written by later M2 packages (B2 scanner upsert, B1 sort-key worker); null/0 until then.
     */
    /** §5 [R5-32] sort tags as read (TSOT/TSOP/TSO2/TSOA, Vorbis *SORT, MP4 so*). */
    val titleSort: String? = null,
    val artistSort: String? = null,
    val albumArtistSort: String? = null,
    val albumSort: String? = null,
    /** §5 [R5-48] / §18.10 [R18.10-02] derived, indexed collation keys. */
    val titleSortKey: String? = null,
    val artistSortKey: String? = null,
    val albumArtistSortKey: String? = null,
    val albumSortKey: String? = null,
    /** §7 [R7-12] `SearchText.fold(title)`, indexed: tiers 1-2 by equality / range. */
    val titleNorm: String? = null,
    /** §5 [R5-41]/[R5-43] path-derived fallback values; `songs_resolved` picks them per [tagMaskEffective]. */
    val pathTitle: String? = null,
    val pathArtist: String? = null,
    val pathAlbum: String? = null,
    val pathTrackNo: Int? = null,
    /** §5 [R5-43] bitmask of [TagMaskField.bit]: fields whose tag is masked off for this song. */
    val tagMaskEffective: Int = 0,
    /** §5 [R5-50] art content hash (cache key), plus the source image identity. */
    val artKey: String? = null,
    val artSourceSize: Long? = null,
    val artSourceMtime: Long? = null,
    /** §15 [R15-10] Picard MusicBrainz IDs and the Discogs release ID (nullable, read-only in the editor). */
    val mbRecordingId: String? = null,
    val mbTrackId: String? = null,
    val mbReleaseId: String? = null,
    val mbReleaseGroupId: String? = null,
    val mbArtistId: String? = null,
    val discogsReleaseId: String? = null,
    val discTotal: Int? = null,
    /** ISO-8601 partial date as tagged; [year] is derived from it. */
    val releaseDate: String? = null,
    /** §5 [R5-29] text was decoded by charset guess; the tag editor warns before re-encoding. */
    val textEncodingGuessed: Boolean = false,
)
