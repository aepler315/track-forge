package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TagFieldsTest {

    @Test
    fun `encode decode round-trips editor fields`() {
        val original = TagFields(
            title = "The Black",
            artist = "Asking Alexandria",
            album = "From Death to Destiny",
            albumArtist = "Asking Alexandria",
            trackNo = 1,
            trackTotal = 13,
            discNo = 1,
            year = 2013,
            genre = "Metal",
            composer = null,
            comment = "note",
            artSource = ArtSource.NONE,
        )
        val back = TagFields.decode(original.encode())
        assertThat(back).isEqualTo(original)
    }

    @Test
    fun `candidate toFields keeps current art when no art url`() {
        val candidate = TagCandidate(title = "Song", artist = "A", source = "musicbrainz")
        val fields = candidate.toFields(currentArt = "doc://cover.jpg")
        assertThat(fields.title).isEqualTo("Song")
        assertThat(fields.artSource).isEqualTo("doc://cover.jpg")
    }

    @Test
    fun `candidate art url becomes user-assigned`() {
        val fields = TagCandidate(title = "S", artUrl = "https://cover/1.jpg").toFields()
        assertThat(fields.artSource).isEqualTo(ArtSource.user("https://cover/1.jpg"))
    }

    @Test
    fun `applying a candidate keeps every value it does not carry (R15-29)`() {
        val current = TagFields(
            title = "Old Title", artist = "Old Artist", album = "Album", albumArtist = "AA",
            trackNo = 4, trackTotal = 12, discNo = 2, year = 1999, genre = "Rock",
            composer = "Someone", comment = "keep me", artSource = "doc://cover.jpg",
        )
        val merged = TagCandidate(title = "New Title", year = 2001).applyTo(current)
        assertThat(merged).isEqualTo(current.copy(title = "New Title", year = 2001))
        // An empty candidate changes nothing.
        assertThat(TagCandidate().applyTo(current)).isEqualTo(current)
    }

    @Test
    fun `applying a candidate overrides what it carries and fills album artist only when missing`() {
        val current = TagFields(title = "T", artist = "A")
        val merged = TagCandidate(artist = "B", genre = "Jazz", artUrl = "https://c/1.jpg").applyTo(current)
        assertThat(merged.artist).isEqualTo("B")
        assertThat(merged.albumArtist).isEqualTo("B")
        assertThat(merged.genre).isEqualTo("Jazz")
        assertThat(merged.artSource).isEqualTo(ArtSource.user("https://c/1.jpg"))
        val keepsAlbumArtist = TagCandidate(artist = "B").applyTo(current.copy(albumArtist = "Various"))
        assertThat(keepsAlbumArtist.albumArtist).isEqualTo("Various")
    }
}
