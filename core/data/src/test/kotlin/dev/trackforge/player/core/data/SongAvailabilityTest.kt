package dev.trackforge.player.core.data

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

/** §5 [R5-05] / [R5-20] greying and prepare-skip decisions. */
class SongAvailabilityTest {

    private fun root(id: Long, availability: RootAvailability, enabled: Boolean = true, removed: Boolean = false) =
        Root(id = id, type = RootType.MAIN, treeUri = "t$id", enabled = enabled, availability = availability, removed = removed)

    private fun song(id: Long, rootId: Long?, folderId: Long = 1, missing: Boolean = false, excluded: Boolean = false) = Song(
        id = id, folderId = folderId, normKey = "k$id", fileName = "f$id", docUri = "d$id",
        title = null, artist = null, albumArtist = null, album = null,
        rootId = rootId, missing = missing, excluded = excluded,
    )

    @Test
    fun `only enabled, unreachable roots are unavailable`() {
        val ids = SongAvailability.unavailableRootIds(
            listOf(
                root(1, RootAvailability.OK),
                root(2, RootAvailability.UNMOUNTED),
                root(3, RootAvailability.PERMISSION_LOST),
                root(4, RootAvailability.UNMOUNTED, enabled = false), // hidden, not greyed
                root(5, RootAvailability.PERMISSION_LOST, enabled = false, removed = true),
            ),
        )
        assertThat(ids).containsExactly(2L, 3L)
    }

    @Test
    fun `songs resolve their root by identity, else by folder`() {
        val folders = listOf(Folder(id = 10, rootId = 2, relPath = "A"), Folder(id = 11, rootId = 1, relPath = "B"))
        val songs = listOf(
            song(1, rootId = 2),
            song(2, rootId = 1),
            song(3, rootId = null, folderId = 10),
            song(4, rootId = null, folderId = 11),
            song(5, rootId = null, folderId = 99),
        )
        assertThat(SongAvailability.unavailableSongIds(songs, setOf(2L), folders)).containsExactly(1L, 3L)
        assertThat(SongAvailability.unavailableSongIds(songs, emptySet(), folders)).isEmpty()
    }

    @Test
    fun `prepare skips missing, excluded and unreachable songs`() {
        assertThat(SongAvailability.unplayableReason(song(1, 1, missing = true), emptySet()))
            .isEqualTo(SongAvailability.Reason.MISSING)
        assertThat(SongAvailability.unplayableReason(song(2, 1, excluded = true), emptySet()))
            .isEqualTo(SongAvailability.Reason.MISSING)
        assertThat(SongAvailability.unplayableReason(song(3, 2), setOf(2L)))
            .isEqualTo(SongAvailability.Reason.ROOT_UNAVAILABLE)
        assertThat(SongAvailability.unplayableReason(song(4, 1), setOf(2L))).isNull()
    }
}
