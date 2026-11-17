package dev.trackforge.player.core.database

import androidx.room.DatabaseView
import androidx.room.Embedded
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.TagMaskField

/**
 * §5 [R5-41]/[R5-42]/[R5-43] (v13): `songs` with every tag-maskable field resolved, display and
 * search side. The view has exactly the [Song] column set, so any DAO may read it into [Song].
 *
 * - title / artist / albumArtist / album / trackNo: the `path*` value when the field's
 *   [TagMaskField.bit] is set in `tagMaskEffective`, or when the raw tag is empty; else the raw
 *   tag. albumArtist derives from `pathArtist` (R5-41 "Artist (and albumArtist)"). An empty raw
 *   tag with no path value keeps the raw value.
 * - disc / year / genre / composer / comment: masked = empty (R5-41 "Disabled genre/composer/
 *   year/disc/etc. = empty"); they have no path derivation.
 *
 * The raw tags stay in `songs` (the tag editor and the scanner read them there). The bit values
 * are [TagMaskField] ordinals: TITLE 1, ARTIST 2, ALBUM_ARTIST 4, ALBUM 8, TRACK 16, DISC 32,
 * YEAR 64, GENRE 128, COMPOSER 256, COMMENT 512 (pinned by SongResolvedTest).
 */
@DatabaseView(viewName = SongResolved.VIEW_NAME, value = SongResolved.SELECT_SQL)
data class SongResolved(
    @Embedded val song: Song,
) {
    companion object {
        const val VIEW_NAME = "songs_resolved"

        /** Shared by the annotation and Migration12To13, so the migrated view text matches Room's. */
        const val SELECT_SQL = "SELECT id, folderId, normKey, fileName, docUri, " +
            "CASE WHEN (tagMaskEffective & 1) != 0 THEN pathTitle " +
            "WHEN title IS NULL OR title = '' THEN COALESCE(pathTitle, title) ELSE title END AS title, " +
            "CASE WHEN (tagMaskEffective & 2) != 0 THEN pathArtist " +
            "WHEN artist IS NULL OR artist = '' THEN COALESCE(pathArtist, artist) ELSE artist END AS artist, " +
            "CASE WHEN (tagMaskEffective & 4) != 0 THEN pathArtist " +
            "WHEN albumArtist IS NULL OR albumArtist = '' THEN COALESCE(pathArtist, albumArtist) ELSE albumArtist END AS albumArtist, " +
            "CASE WHEN (tagMaskEffective & 8) != 0 THEN pathAlbum " +
            "WHEN album IS NULL OR album = '' THEN COALESCE(pathAlbum, album) ELSE album END AS album, " +
            "CASE WHEN (tagMaskEffective & 16) != 0 THEN pathTrackNo ELSE COALESCE(trackNo, pathTrackNo) END AS trackNo, " +
            "trackTotal, " +
            "CASE WHEN (tagMaskEffective & 32) != 0 THEN NULL ELSE discNo END AS discNo, " +
            "CASE WHEN (tagMaskEffective & 64) != 0 THEN NULL ELSE year END AS year, " +
            "CASE WHEN (tagMaskEffective & 128) != 0 THEN NULL ELSE genre END AS genre, " +
            "CASE WHEN (tagMaskEffective & 256) != 0 THEN NULL ELSE composer END AS composer, " +
            "CASE WHEN (tagMaskEffective & 512) != 0 THEN NULL ELSE comment END AS comment, " +
            "durationMs, codec, sampleRate, bitDepth, bitrate, channels, rgTrackGain, rgTrackPeak, rgAlbumGain, " +
            "rgAlbumPeak, r128TrackGain, r128AlbumGain, isCueChild, isCueSource, cueSourceSongId, cueStartMs, cueEndMs, " +
            "artSource, rating, favorite, addedAt, fileMtime, fileSize, missing, rootId, relPath, cueTrackNo, excluded, " +
            "ratingSource, ratingUpdatedAt, tagBpm, titleSort, artistSort, albumArtistSort, albumSort, titleSortKey, " +
            "artistSortKey, albumArtistSortKey, albumSortKey, titleNorm, pathTitle, pathArtist, pathAlbum, pathTrackNo, " +
            "tagMaskEffective, artKey, artSourceSize, artSourceMtime, mbRecordingId, mbTrackId, mbReleaseId, " +
            "mbReleaseGroupId, mbArtistId, discogsReleaseId, " +
            "CASE WHEN (tagMaskEffective & 32) != 0 THEN NULL ELSE discTotal END AS discTotal, " +
            "releaseDate, textEncodingGuessed FROM songs"
    }
}
