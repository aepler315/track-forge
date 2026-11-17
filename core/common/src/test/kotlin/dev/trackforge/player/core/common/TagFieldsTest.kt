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

    /** §15 [R15-29]: applying a candidate keeps every value the candidate does not carry (BN-439). */
    @Test
    fun `candidate apply keeps current values where the candidate field is null`() {
        val current = TagFields(
            title = "Old Title",
            artist = "Old Artist",
            album = "Old Album",
            albumArtist = "Various Artists",
            trackNo = 3,
            trackTotal = 12,
            discNo = 2,
            year = 1999,
            genre = "Rock",
            composer = "Someone",
            comment = "keep me",
            artSource = "doc://cover.jpg",
        )
        val candidate = TagCandidate(title = "New Title", artist = "New Artist", year = 2001)
        val applied = candidate.toFields(current)
        assertThat(applied).isEqualTo(
            current.copy(title = "New Title", artist = "New Artist", year = 2001),
        )
    }

    @Test
    fun `candidate apply - album artist falls back to the candidate artist only when nothing was there`() {
        val candidate = TagCandidate(artist = "Band")
        assertThat(candidate.toFields(TagFields(albumArtist = "Various Artists")).albumArtist).isEqualTo("Various Artists")
        assertThat(candidate.toFields(TagFields()).albumArtist).isEqualTo("Band")
        assertThat(TagCandidate(artist = "Band", albumArtist = "Band AA").toFields(TagFields(albumArtist = "Old")).albumArtist).isEqualTo("Band AA")
    }

    @Test
    fun `an empty candidate changes nothing`() {
        val current = TagFields(title = "T", artist = "A", trackNo = 1, artSource = ArtSource.user("doc://u.jpg"))
        assertThat(TagCandidate().toFields(current)).isEqualTo(current)
    }
}
