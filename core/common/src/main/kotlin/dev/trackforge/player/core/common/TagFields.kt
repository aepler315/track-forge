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
    /** M1 form: applies the candidate over empty fields, keeping only [currentArt]. Prefer [toFields] with the current fields. */
    fun toFields(currentArt: String? = null): TagFields = toFields(TagFields(artSource = currentArt))

    /**
     * §15 [R15-29] lossless apply: every field the candidate leaves null keeps its [current] value.
     * Album artist: the candidate's album artist, else the current album artist, else the
     * candidate's artist (only when nothing was there). Art: the candidate's art URL as a
     * user-assigned source, else the current art. BN-439.
     */
    fun toFields(current: TagFields): TagFields = TagFields(
        title = title ?: current.title,
        artist = artist ?: current.artist,
        album = album ?: current.album,
        albumArtist = albumArtist ?: current.albumArtist ?: artist,
        trackNo = trackNo ?: current.trackNo,
        trackTotal = trackTotal ?: current.trackTotal,
        discNo = discNo ?: current.discNo,
        year = year ?: current.year,
        genre = genre ?: current.genre,
        composer = composer ?: current.composer,
        comment = comment ?: current.comment,
        artSource = artUrl?.let { ArtSource.user(it) } ?: current.artSource,
    )
}
