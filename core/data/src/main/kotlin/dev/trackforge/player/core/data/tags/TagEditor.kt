package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.model.Song

/** Pure apply/extract for the §15 editor. File writes (TagLib) are a later binding. */
object TagEditor {

    fun fromSong(song: Song): TagFields = TagFields(
        title = song.title,
        artist = song.artist,
        album = song.album,
        albumArtist = song.albumArtist,
        trackNo = song.trackNo,
        trackTotal = song.trackTotal,
        discNo = song.discNo,
        year = song.year,
        genre = song.genre,
        composer = song.composer,
        comment = song.comment,
        artSource = song.artSource,
    )

    fun apply(song: Song, fields: TagFields): Song {
        val art = fields.artSource?.let { raw ->
            when {
                raw.isBlank() -> ArtSource.NONE
                raw == ArtSource.NONE -> ArtSource.NONE
                raw.startsWith(ArtSource.EMBEDDED_PREFIX) -> raw
                raw.startsWith(ArtSource.USER_PREFIX) -> raw
                else -> ArtSource.user(raw)
            }
        } ?: song.artSource
        return song.copy(
            title = fields.title,
            artist = fields.artist,
            album = fields.album,
            albumArtist = fields.albumArtist,
            trackNo = fields.trackNo,
            trackTotal = fields.trackTotal,
            discNo = fields.discNo,
            year = fields.year,
            genre = fields.genre,
            composer = fields.composer,
            comment = fields.comment,
            artSource = art,
        )
    }
}
