package dev.trackforge.player.feature.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import org.junit.jupiter.api.Test

/** The Folders list-detail levels (§18.0a [R18.0a-02], §18.2 [R18.2-03]). */
class FolderLevelsTest {

    private val root = Folder(id = 1, rootId = 1, relPath = "")
    private val rock = Folder(id = 2, rootId = 1, relPath = "Rock", parentId = 1)
    private val jazz = Folder(id = 3, rootId = 1, relPath = "Jazz", parentId = 1)
    private val album = Folder(id = 4, rootId = 1, relPath = "Rock/Album", parentId = 2)
    // Parent 99 is hidden from browse (e.g. PRIVATE while not revealed): this one is top level.
    private val orphan = Folder(id = 5, rootId = 1, relPath = "Loose", parentId = 99)
    private val all = listOf(root, rock, jazz, album, orphan)

    @Test
    fun `the top level is folders without a visible parent`() {
        assertThat(FolderLevels.childrenOf(all, null).map { it.id }).containsExactly(1L, 5L).inOrder()
    }

    @Test
    fun `children are sorted case-insensitively by path`() {
        assertThat(FolderLevels.childrenOf(all, 1L).map { it.relPath }).containsExactly("Jazz", "Rock").inOrder()
    }

    @Test
    fun `the list pane shows the selected folder's level`() {
        // Nothing selected: the top level.
        assertThat(FolderLevels.listLevel(all, null).map { it.id }).containsExactly(1L, 5L)
        // Rock selected: its siblings under the root.
        assertThat(FolderLevels.listLevel(all, rock).map { it.id }).containsExactly(3L, 2L).inOrder()
        // A top-level folder selected: the top level.
        assertThat(FolderLevels.listLevel(all, root).map { it.id }).containsExactly(1L, 5L)
        // A folder whose parent is hidden: the top level.
        assertThat(FolderLevels.listLevel(all, orphan).map { it.id }).containsExactly(1L, 5L)
    }

    @Test
    fun `Back goes to the parent, or the top level when the parent is hidden`() {
        assertThat(FolderLevels.parentOf(all, album)).isEqualTo(2L)
        assertThat(FolderLevels.parentOf(all, root)).isNull()
        assertThat(FolderLevels.parentOf(all, orphan)).isNull()
    }
}
