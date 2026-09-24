package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A canonical song (§4). Variants and stems attach to this row; they are never browsed/searched directly. */
@Entity(tableName = "songs")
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
)
