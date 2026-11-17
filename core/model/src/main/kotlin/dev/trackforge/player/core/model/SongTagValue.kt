package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index

/**
 * §4 `song_tag_values`: one value of a list-valued tag field, ordered by [ordinal] (§5 [R5-28]).
 * The `songs` scalar columns (`artist`, `albumArtist`, `genre`, `composer`) are the `'; '`-joined
 * display strings of these rows. Until TagLib PropertyMap lands every list has one element.
 */
@Entity(
    tableName = "song_tag_values",
    primaryKeys = ["songId", "field", "ordinal"],
    indices = [Index(value = ["field", "value"])],
)
data class SongTagValue(
    val songId: Long,
    val field: TagValueField,
    val ordinal: Int,
    val value: String,
) {
    companion object {
        /** Single-element lists from a song's scalar display columns (pre-PropertyMap, §5 [R5-28]). */
        fun fromScalars(song: Song): List<SongTagValue> = listOfNotNull(
            song.artist?.let { TagValueField.ARTIST to it },
            song.albumArtist?.let { TagValueField.ALBUM_ARTIST to it },
            song.genre?.let { TagValueField.GENRE to it },
            song.composer?.let { TagValueField.COMPOSER to it },
        ).filter { it.second.isNotBlank() }
            .map { (field, value) -> SongTagValue(song.id, field, 0, value) }
    }
}
