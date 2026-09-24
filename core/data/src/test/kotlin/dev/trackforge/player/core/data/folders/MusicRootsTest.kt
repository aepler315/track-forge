package dev.trackforge.player.core.data.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import org.junit.jupiter.api.Test

class MusicRootsTest {

    @Test
    fun `displayLabel uses the last path segment of a SAF tree URI`() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        assertThat(MusicRoots.displayLabel(uri)).isEqualTo("Music")
    }

    @Test
    fun `displayLabel uses the last segment of a filesystem path`() {
        assertThat(MusicRoots.displayLabel("/storage/emulated/0/Music/Rock")).isEqualTo("Rock")
        assertThat(MusicRoots.displayLabel("")).isEqualTo("(unset)")
    }

    @Test
    fun `move reindexes sortOrder`() {
        val roots = listOf(root(1, 0), root(2, 1), root(3, 2))
        val moved = MusicRoots.move(roots, from = 2, to = 0)
        assertThat(moved.map { it.id }).containsExactly(3L, 1L, 2L).inOrder()
        assertThat(moved.map { it.sortOrder }).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun `move out of range is a no-op`() {
        val roots = listOf(root(1, 0), root(2, 1))
        assertThat(MusicRoots.move(roots, from = -1, to = 0)).isEqualTo(roots)
        assertThat(MusicRoots.move(roots, from = 0, to = 9)).isEqualTo(roots)
        assertThat(MusicRoots.move(roots, from = 0, to = 0)).isEqualTo(roots)
    }

    @Test
    fun `setEnabled and setWatch flip only the target`() {
        val roots = listOf(root(1, 0, enabled = true, watch = true), root(2, 1))
        val disabled = MusicRoots.setEnabled(roots, id = 1, enabled = false)
        assertThat(disabled[0].enabled).isFalse()
        assertThat(disabled[1].enabled).isTrue()
        val unwatched = MusicRoots.setWatch(roots, id = 2, watch = false)
        assertThat(unwatched[0].watch).isTrue()
        assertThat(unwatched[1].watch).isFalse()
        assertThat(MusicRoots.setEnabled(roots, id = 99, enabled = false)).isEqualTo(roots)
    }

    @Test
    fun `setType changes only the target root`() {
        val roots = listOf(root(1, 0), root(2, 1, type = RootType.STEMS))
        val next = MusicRoots.setType(roots, id = 2, type = RootType.INSTRUMENTAL)
        assertThat(next[0].type).isEqualTo(RootType.MAIN)
        assertThat(next[1].type).isEqualTo(RootType.INSTRUMENTAL)
    }

    @Test
    fun `remove reindexes and clears mappedMainRootId`() {
        val roots = listOf(
            root(1, 0),
            root(2, 1, type = RootType.INSTRUMENTAL, mappedMainRootId = 1),
            root(3, 2, type = RootType.STEMS, mappedMainRootId = 1),
        )
        val next = MusicRoots.remove(roots, id = 1)
        assertThat(next.map { it.id }).containsExactly(2L, 3L).inOrder()
        assertThat(next.map { it.sortOrder }).containsExactly(0, 1).inOrder()
        assertThat(next.map { it.mappedMainRootId }).containsExactly(null, null)
    }

    @Test
    fun `remove of unknown id still densifies sortOrder`() {
        val roots = listOf(root(1, 0), root(2, 5))
        val next = MusicRoots.remove(roots, id = 99)
        assertThat(next.map { it.id }).containsExactly(1L, 2L).inOrder()
        assertThat(next.map { it.sortOrder }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `append assigns the next sortOrder`() {
        val added = MusicRoots.append(listOf(root(1, 0), root(2, 1)), "tree://c", RootType.STEMS)
        assertThat(added.sortOrder).isEqualTo(2)
        assertThat(added.type).isEqualTo(RootType.STEMS)
        assertThat(added.treeUri).isEqualTo("tree://c")
        assertThat(added.enabled).isTrue()
        assertThat(added.watch).isTrue()
    }

    private fun root(
        id: Long,
        sortOrder: Int,
        type: RootType = RootType.MAIN,
        enabled: Boolean = true,
        watch: Boolean = true,
        mappedMainRootId: Long? = null,
    ) = Root(
        id = id,
        type = type,
        treeUri = "tree://$id",
        enabled = enabled,
        sortOrder = sortOrder,
        watch = watch,
        mappedMainRootId = mappedMainRootId,
    )
}
