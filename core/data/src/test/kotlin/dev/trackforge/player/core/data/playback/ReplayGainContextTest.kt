package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

/** §8.8 [R8.8-01] Smart ReplayGain album context. */
class ReplayGainContextTest {

    private fun song(id: Long, album: String?, folderId: Long = 1) = Song(
        id = id, folderId = folderId, normKey = "k$id", fileName = "f$id", docUri = "d$id",
        title = null, artist = null, albumArtist = null, album = album,
    )

    @Test
    fun `an album playback context is always an album context`() {
        val s = song(1, null)
        assertThat(ReplayGainContext.isAlbumContext(s, PlaybackContext.ALBUM, listOf(s), 0, null)).isTrue()
    }

    @Test
    fun `adjacent rows on the same album key make an album context`() {
        val a1 = song(1, "A")
        val a2 = song(2, "A")
        val b = song(3, "B")
        val a1OtherFolder = song(4, "A", folderId = 2)
        val queue = listOf(b, a1, a2)
        assertThat(ReplayGainContext.isAlbumContext(a1, null, queue, 1, null)).isTrue() // next row
        assertThat(ReplayGainContext.isAlbumContext(a2, null, queue, 2, null)).isTrue() // previous row
        assertThat(ReplayGainContext.isAlbumContext(b, null, queue, 0, null)).isFalse()
        // Same title in another folder is another album (§5 album key = folder + title).
        assertThat(ReplayGainContext.isAlbumContext(a1OtherFolder, null, listOf(a1OtherFolder, a2), 0, null)).isFalse()
        // No album tag: never an album context outside an album playback context.
        val untagged = song(5, null)
        assertThat(ReplayGainContext.isAlbumContext(untagged, null, listOf(untagged, song(6, null)), 0, null)).isFalse()
        // A song queued alone in a list context.
        assertThat(ReplayGainContext.isAlbumContext(a1, PlaybackContext.LIST, listOf(a1), 0, null)).isFalse()
    }

    @Test
    fun `a song without a row compares with the song it follows`() {
        val a1 = song(1, "A")
        val a2 = song(2, "A")
        assertThat(ReplayGainContext.isAlbumContext(a2, null, listOf(a1), -1, previous = a1)).isTrue()
        assertThat(ReplayGainContext.isAlbumContext(a2, null, listOf(a1), -1, previous = song(3, "B"))).isFalse()
        assertThat(ReplayGainContext.isAlbumContext(a2, null, emptyList(), -1, previous = null)).isFalse()
    }

    @Test
    fun `the row is the current one, else the next occurrence, else an earlier one`() {
        val songs = listOf(song(1, "A"), song(2, "A"), song(1, "A"), song(3, "A"))
        assertThat(ReplayGainContext.rowOf(1, songs, currentIndex = 2)).isEqualTo(2)
        assertThat(ReplayGainContext.rowOf(1, songs, currentIndex = 1)).isEqualTo(2)
        assertThat(ReplayGainContext.rowOf(2, songs, currentIndex = 3)).isEqualTo(1)
        assertThat(ReplayGainContext.rowOf(9, songs, currentIndex = 0)).isEqualTo(-1)
        assertThat(ReplayGainContext.rowOf(3, songs, currentIndex = -1)).isEqualTo(3)
    }
}
