package dev.trackforge.player.core.database

import androidx.room.DatabaseView

// Bits of `TagMaskField` as literals: annotation SQL must be a compile-time constant.
// SongResolvedTest checks them against the enum.
private const val MASK_TITLE = 1
private const val MASK_ARTIST = 2
private const val MASK_ALBUM_ARTIST = 4
private const val MASK_ALBUM = 8
private const val MASK_TRACK = 16
private const val MASK_DISC = 32
private const val MASK_YEAR = 64
private const val MASK_GENRE = 128
private const val MASK_COMPOSER = 256
private const val MASK_COMMENT = 512

internal const val SONGS_RESOLVED_SQL =
    "SELECT songs.id AS songId, songs.folderId AS folderId, songs.fileName AS fileName, songs.relPath AS relPath, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_TITLE) != 0 OR TRIM(COALESCE(songs.title, '')) = '' " +
        "THEN songs.pathTitle ELSE songs.title END AS title, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_ARTIST) != 0 OR TRIM(COALESCE(songs.artist, '')) = '' " +
        "THEN songs.pathArtist ELSE songs.artist END AS artist, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_ALBUM_ARTIST) != 0 OR TRIM(COALESCE(songs.albumArtist, '')) = '' " +
        "THEN songs.pathArtist ELSE songs.albumArtist END AS albumArtist, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_ALBUM) != 0 OR TRIM(COALESCE(songs.album, '')) = '' " +
        "THEN songs.pathAlbum ELSE songs.album END AS album, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_TRACK) != 0 OR songs.trackNo IS NULL " +
        "THEN songs.pathTrackNo ELSE songs.trackNo END AS trackNo, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_DISC) != 0 THEN NULL ELSE songs.discNo END AS discNo, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_YEAR) != 0 THEN NULL ELSE songs.year END AS year, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_GENRE) != 0 THEN NULL ELSE songs.genre END AS genre, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_COMPOSER) != 0 THEN NULL ELSE songs.composer END AS composer, " +
        "CASE WHEN (songs.tagMaskEffective & $MASK_COMMENT) != 0 THEN NULL ELSE songs.comment END AS comment " +
        "FROM songs"

/**
 * §5 [R5-41]..[R5-43]: the tag values to display and index. A field reads its path-derived value
 * when the folder mask disables it or its tag is empty; fields with no derivation (disc, year,
 * genre, composer, comment) read as null when masked.
 */
@DatabaseView(viewName = "songs_resolved", value = SONGS_RESOLVED_SQL)
data class SongResolved(
    val songId: Long,
    val folderId: Long,
    val fileName: String,
    val relPath: String?,
    val title: String?,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val trackNo: Int?,
    val discNo: Int?,
    val year: Int?,
    val genre: String?,
    val composer: String?,
    val comment: String?,
)
