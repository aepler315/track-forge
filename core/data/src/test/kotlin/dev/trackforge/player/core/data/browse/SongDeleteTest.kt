package dev.trackforge.player.core.data.browse

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class SongDeleteTest {

    @Test
    fun `regular songs with a docUri can be deleted`() {
        assertThat(SongDelete.canDeleteFile(song(docUri = "content://a", isCueChild = false))).isTrue()
        assertThat(SongDelete.canDeleteFile(song(docUri = "", isCueChild = false))).isFalse()
    }

    @Test
    fun `cue children are not deleted as files`() {
        assertThat(SongDelete.canDeleteFile(song(docUri = "content://cue", isCueChild = true))).isFalse()
    }

    @Test
    fun `confirm message names the file`() {
        assertThat(SongDelete.confirmMessage(song(fileName = "Track.flac", title = "Track")))
            .contains("Track.flac")
        assertThat(SongDelete.confirmMessage(song(fileName = "  ", title = "Solo")))
            .contains("Solo")
    }

    private fun song(
        docUri: String = "content://x",
        fileName: String = "Song.flac",
        title: String? = "Song",
        isCueChild: Boolean = false,
    ) = Song(
        folderId = 1,
        normKey = "k",
        fileName = fileName,
        docUri = docUri,
        title = title,
        artist = "A",
        albumArtist = null,
        album = "B",
        isCueChild = isCueChild,
    )
}
