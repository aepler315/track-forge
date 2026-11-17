package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ShuffleOrderTest {

    @Test
    fun `EXCL_SHUFFLE drops songs only when honorExclusions is set`() {
        val open = Folder(id = 1, rootId = 1, relPath = "Open")
        val hidden = Folder(id = 2, rootId = 1, relPath = "Skip", flags = FolderFlag.EXCL_SHUFFLE.bit)
        val child = Folder(id = 3, rootId = 1, relPath = "Skip/Inner", parentId = 2)
        val recursiveParent = Folder(
            id = 4,
            rootId = 1,
            relPath = "Vault",
            flags = FolderFlag.EXCL_SHUFFLE.bit,
            flagsRecursive = FolderFlag.EXCL_SHUFFLE.bit,
        )
        val nested = Folder(id = 5, rootId = 1, relPath = "Vault/Deep", parentId = 4)
        val songs = listOf(
            song(1, folderId = 1),
            song(2, folderId = 2),
            song(3, folderId = 3),
            song(4, folderId = 5),
        )
        val folders = listOf(open, hidden, child, recursiveParent, nested)

        val kept = ShuffleOrder.withoutExcluded(songs, folders, honorExclusions = true).map { it.id }
        // Folder 2 is flagged but not recursive, so its child (song 3) stays in the pool.
        assertThat(kept).containsExactly(1L, 3L)
        assertThat(ShuffleOrder.withoutExcluded(songs, folders, honorExclusions = false).map { it.id })
            .containsExactly(1L, 2L, 3L, 4L)
            .inOrder()
    }

    @Test
    fun `album blocks shuffle albums but keep track order inside each album`() {
        val songs = listOf(
            song(1, album = "A", trackNo = 1),
            song(2, album = "A", trackNo = 2),
            song(3, album = "B", trackNo = 1),
            song(4, album = "B", trackNo = 2),
        )
        val ids = ShuffleOrder.orderIds(
            ids = songs.map { it.id },
            songs = songs,
            mode = ShuffleMode.ALBUM_BLOCKS,
            random = Random(0),
        )
        val a = ids.filter { it in setOf(1L, 2L) }
        val b = ids.filter { it in setOf(3L, 4L) }
        assertThat(a).containsExactly(1L, 2L).inOrder()
        assertThat(b).containsExactly(3L, 4L).inOrder()
        assertThat(ids.toSet()).isEqualTo(setOf(1L, 2L, 3L, 4L))
    }

    @Test
    fun `artist blocks keep each artist contiguous`() {
        val songs = listOf(
            song(1, artist = "Ann"),
            song(2, artist = "Bob"),
            song(3, artist = "Ann"),
            song(4, artist = "Bob"),
        )
        val ids = ShuffleOrder.orderIds(
            ids = songs.map { it.id },
            songs = songs,
            mode = ShuffleMode.ARTIST_BLOCKS,
            random = Random(1),
        )
        val firstArtist = songs.first { it.id == ids[0] }.artist
        val run = ids.takeWhile { id -> songs.first { it.id == id }.artist == firstArtist }
        assertThat(run).hasSize(2)
    }

    @Test
    fun `anti-repeat rotates so the next song is not in the recent window`() {
        val songs = (1L..5L).map { song(it) }
        val ids = ShuffleOrder.orderIds(
            ids = songs.map { it.id },
            songs = songs,
            mode = ShuffleMode.SONGS,
            random = Random(2),
            recentIds = listOf(1, 2, 3, 4, 5),
            antiRepeatWindow = 3,
        )
        val banned = setOf(3L, 4L, 5L)
        assertThat(ids.first()).isNotIn(banned)
    }

    @Test
    fun `OFF returns the input order`() {
        val songs = listOf(song(1), song(2), song(3))
        assertThat(
            ShuffleOrder.orderIds(listOf(1, 2, 3), songs, ShuffleMode.OFF, random = Random(99)),
        ).containsExactly(1L, 2L, 3L).inOrder()
    }

    @Test
    fun `parse and encode round-trip the settings dropdown values`() {
        assertThat(ShuffleOrder.parseMode("album_blocks")).isEqualTo(ShuffleMode.ALBUM_BLOCKS)
        assertThat(ShuffleOrder.parseMode("")).isEqualTo(ShuffleMode.SONGS)
        assertThat(ShuffleOrder.encodeMode(ShuffleMode.ARTIST_BLOCKS)).isEqualTo("artist_blocks")
        assertThat(ShuffleOrder.encodeMode(ShuffleMode.OFF)).isEqualTo("songs")
    }

    @Test
    fun `anti-repeat is a stable partition with recent songs last, oldest first`() {
        // recent: oldest → newest
        val ordered = ShuffleOrder.avoidRecent(
            ids = listOf(5, 1, 4, 2, 3),
            recentIds = listOf(1, 2, 3),
            window = 32,
        )
        assertThat(ordered).containsExactly(5L, 4L, 1L, 2L, 3L).inOrder()
    }

    @Test
    fun `effective window is min of window and pool minus one, zero disables`() {
        assertThat(ShuffleOrder.effectiveWindow(32, 5)).isEqualTo(4)
        assertThat(ShuffleOrder.effectiveWindow(2, 50)).isEqualTo(2)
        assertThat(ShuffleOrder.effectiveWindow(0, 50)).isEqualTo(0)
        assertThat(ShuffleOrder.effectiveWindow(900, 10_000)).isEqualTo(500)
        // Window 0: order untouched.
        assertThat(ShuffleOrder.avoidRecent(listOf(1, 2, 3), listOf(1L), 0)).containsExactly(1L, 2L, 3L).inOrder()
        // Effective window = pool − 1 keeps the only allowed song first.
        assertThat(ShuffleOrder.avoidRecent(listOf(1, 2, 3), listOf(9L, 1L, 2L, 3L), 32).first()).isEqualTo(1L)
    }

    @Test
    fun `seeded order is deterministic per seed`() {
        val songs = (1L..20L).map { song(it) }
        val ids = songs.map { it.id }
        val a = ShuffleOrder.seededOrder(ids, songs, ShuffleMode.SONGS, seed = 42L)
        val b = ShuffleOrder.seededOrder(ids, songs, ShuffleMode.SONGS, seed = 42L)
        val c = ShuffleOrder.seededOrder(ids, songs, ShuffleMode.SONGS, seed = 43L)
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
        assertThat(a.toSet()).isEqualTo(ids.toSet())
    }

    @Test
    fun `stored within_context reads as songs`() {
        assertThat(ShuffleOrder.parseMode("within_context")).isEqualTo(ShuffleMode.SONGS)
        assertThat(ShuffleOrder.encodeMode(ShuffleMode.WITHIN_CONTEXT)).isEqualTo("songs")
    }
    private fun song(
        id: Long,
        folderId: Long = 1,
        artist: String? = "Artist",
        album: String? = "Album",
        trackNo: Int? = null,
    ) = Song(
        id = id,
        folderId = folderId,
        normKey = "k/$id",
        fileName = "$id.flac",
        docUri = "doc://$id",
        title = "Song $id",
        artist = artist,
        albumArtist = null,
        album = album,
        trackNo = trackNo,
    )
}
