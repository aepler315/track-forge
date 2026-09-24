package dev.trackforge.player.core.data.tags

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class TagEditorTest {

    @Test
    fun `apply writes editor fields onto the song`() {
        val song = sample()
        val next = TagEditor.apply(
            song,
            TagFields(title = "New", artist = "A", album = "B", year = 2020, artSource = "picked.jpg"),
        )
        assertThat(next.title).isEqualTo("New")
        assertThat(next.artist).isEqualTo("A")
        assertThat(next.album).isEqualTo("B")
        assertThat(next.year).isEqualTo(2020)
        assertThat(next.artSource).isEqualTo(ArtSource.user("picked.jpg"))
        assertThat(next.docUri).isEqualTo(song.docUri)
        assertThat(next.rating).isEqualTo(song.rating)
    }

    @Test
    fun `fromSong captures the editor field set`() {
        val fields = TagEditor.fromSong(sample().copy(title = "T", comment = "c"))
        assertThat(fields.title).isEqualTo("T")
        assertThat(fields.comment).isEqualTo("c")
    }

    private fun sample() = Song(
        id = 1,
        folderId = 1,
        normKey = "a/s",
        fileName = "S.flac",
        docUri = "doc://S.flac",
        title = "Old",
        artist = "X",
        albumArtist = "X",
        album = "Y",
        rating = 6,
    )
}
