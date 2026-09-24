package dev.trackforge.player.core.data.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.hasFlag
import org.junit.jupiter.api.Test

class FolderRulesTest {

    @Test
    fun `natural sort puts track 2 before track 10`() {
        val names = listOf("Track 10", "Track 2", "Track 1")
        assertThat(names.sortedWith(FolderRules.NaturalSort))
            .containsExactly("Track 1", "Track 2", "Track 10")
            .inOrder()
    }

    @Test
    fun `tree hides children until the parent is expanded`() {
        val root = folder(1, relPath = "", parentId = null)
        val artist = folder(2, relPath = "A7X", parentId = 1)
        val album = folder(3, relPath = "A7X/City Of Evil", parentId = 2)
        val folders = listOf(root, artist, album)

        val collapsed = FolderRules.visibleRows(folders, expandedIds = emptySet())
        assertThat(collapsed.map { it.folder.id }).containsExactly(1L)
        assertThat(collapsed.single().hasChildren).isTrue()
        assertThat(collapsed.single().expanded).isFalse()

        val mid = FolderRules.visibleRows(folders, expandedIds = setOf(1L))
        assertThat(mid.map { it.folder.id }).containsExactly(1L, 2L).inOrder()
        assertThat(mid[1].depth).isEqualTo(1)

        val open = FolderRules.visibleRows(folders, expandedIds = setOf(1L, 2L))
        assertThat(open.map { it.displayName }).containsExactly("(root)", "A7X", "City Of Evil").inOrder()
        assertThat(open[2].depth).isEqualTo(2)
    }

    @Test
    fun `siblings sort naturally by display name`() {
        val root = folder(1, relPath = "", parentId = null)
        val ten = folder(2, relPath = "Track 10", parentId = 1)
        val two = folder(3, relPath = "Track 2", parentId = 1)
        val rows = FolderRules.visibleRows(listOf(root, ten, two), expandedIds = setOf(1L))
        assertThat(rows.drop(1).map { it.displayName }).containsExactly("Track 2", "Track 10").inOrder()
    }

    @Test
    fun `flag glyphs mark recursive bits with an arrow`() {
        val folder = folder(
            1,
            flags = FolderFlag.PRIVATE.bit or FolderFlag.EXCL_STATS.bit,
            flagsRecursive = FolderFlag.PRIVATE.bit,
        )
        assertThat(FolderRules.flagGlyphs(folder)).containsExactly("stats", "private↓").inOrder()
    }

    @Test
    fun `clearing a flag also clears its recursive bit`() {
        val on = FolderRules.setFlag(folder(1), FolderFlag.PRIVATE, on = true)
        val rec = FolderRules.setRecursive(on, FolderFlag.PRIVATE, on = true)
        assertThat(rec.flags.hasFlag(FolderFlag.PRIVATE)).isTrue()
        assertThat(rec.flagsRecursive.hasFlag(FolderFlag.PRIVATE)).isTrue()

        val off = FolderRules.setFlag(rec, FolderFlag.PRIVATE, on = false)
        assertThat(off.flags.hasFlag(FolderFlag.PRIVATE)).isFalse()
        assertThat(off.flagsRecursive.hasFlag(FolderFlag.PRIVATE)).isFalse()
    }

    @Test
    fun `turning recursive on also turns the flag on`() {
        val rec = FolderRules.setRecursive(folder(1), FolderFlag.EXCL_SEARCH, on = true)
        assertThat(rec.flags.hasFlag(FolderFlag.EXCL_SEARCH)).isTrue()
        assertThat(rec.flagsRecursive.hasFlag(FolderFlag.EXCL_SEARCH)).isTrue()
    }

    @Test
    fun `tag mask disable adds the field, enable removes it`() {
        val disabled = FolderRules.setTagFieldEnabled(folder(1), TagMaskField.ARTIST, enabled = false)
        assertThat(disabled.disabledTagFields).containsExactly(TagMaskField.ARTIST)
        val enabled = FolderRules.setTagFieldEnabled(disabled, TagMaskField.ARTIST, enabled = true)
        assertThat(enabled.disabledTagFields).isEmpty()
    }

    @Test
    fun `default expanded ids are the forest roots`() {
        val a = folder(1, relPath = "", parentId = null)
        val b = folder(2, relPath = "A", parentId = 1)
        val other = folder(10, relPath = "", parentId = null)
        assertThat(FolderRules.defaultExpandedIds(listOf(a, b, other))).containsExactly(1L, 10L)
    }

    private fun folder(
        id: Long,
        relPath: String = "",
        parentId: Long? = null,
        flags: Int = 0,
        flagsRecursive: Int = 0,
    ) = Folder(
        id = id,
        rootId = 1,
        relPath = relPath,
        parentId = parentId,
        flags = flags,
        flagsRecursive = flagsRecursive,
    )
}
