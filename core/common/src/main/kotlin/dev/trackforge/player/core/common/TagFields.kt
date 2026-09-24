package dev.trackforge.player.core.common

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * §15 tag-editor fields. Encoded as the [tag_backups] blob so save/restore round-trips
 * without TagLib. Art is stored as an ArtSource string (user-assigned when the editor sets it).
 */
@Serializable
data class TagFields(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNo: Int? = null,
    val trackTotal: Int? = null,
    val discNo: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val composer: String? = null,
    val comment: String? = null,
    val artSource: String? = null,
) {
    fun encode(): ByteArray = JSON.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun decode(blob: ByteArray): TagFields =
            JSON.decodeFromString(serializer(), blob.toString(Charsets.UTF_8))

        fun blankToNull(value: String): String? = value.trim().ifEmpty { null }

        fun parseInt(value: String): Int? = value.trim().toIntOrNull()
    }
}

/** One Fetch candidate from MusicBrainz / Discogs (§15). */
data class TagCandidate(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNo: Int? = null,
    val trackTotal: Int? = null,
    val discNo: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val composer: String? = null,
    val comment: String? = null,
    val artUrl: String? = null,
    val source: String = "musicbrainz",
) {
    fun toFields(currentArt: String? = null): TagFields = TagFields(
        title = title,
        artist = artist,
        album = album,
        albumArtist = albumArtist ?: artist,
        trackNo = trackNo,
        trackTotal = trackTotal,
        discNo = discNo,
        year = year,
        genre = genre,
        composer = composer,
        comment = comment,
        artSource = artUrl?.let { ArtSource.user(it) } ?: currentArt,
    )
}
