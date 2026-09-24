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
}
