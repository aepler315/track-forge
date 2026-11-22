package dev.trackforge.player.core.ui

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Multi-select state and bulk actions [R18.2-06]. */
class SelectionModeTest {

    @Test
    fun `selection mode is active only while something is selected`() {
        var s = SelectionState<Long>()
        assertThat(s.active).isFalse()
        s = s.toggle(7)
        assertThat(s.active).isTrue()
        assertThat(s.count).isEqualTo(1)
        assertThat(s.isSelected(7)).isTrue()
        s = s.toggle(7)
        assertThat(s.active).isFalse()
    }

    @Test
    fun `select all adds every key and reports all selected`() {
        val keys = listOf(1L, 2L, 3L)
        val s = SelectionState<Long>().toggle(2).selectAll(keys)
        assertThat(s.selected).containsExactlyElementsIn(keys)
        assertThat(s.allSelected(keys.size)).isTrue()
        assertThat(s.toggle(1).allSelected(keys.size)).isFalse()
        assertThat(SelectionState<Long>().allSelected(0)).isFalse()
    }

    @Test
    fun `clear leaves selection mode`() {
        assertThat(SelectionState(setOf(1L, 2L)).clear()).isEqualTo(SelectionState<Long>())
    }

    @Test
    fun `retain drops keys that left the list and keeps the instance when nothing changed`() {
        val s = SelectionState(setOf(1L, 2L, 3L))
        assertThat(s.retain(listOf(2L, 3L, 4L)).selected).containsExactly(2L, 3L)
        assertThat(s.retain(setOf(1L, 2L, 3L, 9L))).isSameInstanceAs(s)
    }

    @Test
    fun `bulk actions apply in list order, not tap order`() {
        val s = SelectionState<Long>().toggle(30).toggle(10).toggle(20)
        assertThat(s.inListOrder(listOf(10L, 15L, 20L, 30L))).containsExactly(10L, 20L, 30L).inOrder()
    }

    @Test
    fun `the same song twice in a playlist is two selectable items`() {
        val s = SelectionState<String>().toggle("item-1").toggle("item-2")
        assertThat(s.count).isEqualTo(2)
    }

    @Test
    fun `remove is a playlist-only action`() {
        assertThat(SelectionMode.actions(inPlaylist = false)).containsExactly(
            BulkAction.PLAY, BulkAction.PLAY_NEXT, BulkAction.ADD_TO_QUEUE, BulkAction.ADD_TO_PLAYLIST,
        ).inOrder()
        assertThat(SelectionMode.actions(inPlaylist = true)).contains(BulkAction.REMOVE)
        assertThat(BulkAction.entries.map { it.label })
            .containsExactly("Play", "Play next", "Add to queue", "Add to playlist", "Remove").inOrder()
    }

    @Test
    fun `titles and sheet copy`() {
        assertThat(SelectionMode.title(3)).isEqualTo("3 selected")
        assertThat(AddToPlaylist.heading(1)).isEqualTo("Add to playlist")
        assertThat(AddToPlaylist.heading(4)).isEqualTo("Add 4 songs to playlist")
        assertThat(AddToPlaylist.supporting(PlaylistChoice(1, "A"))).isNull()
        assertThat(AddToPlaylist.supporting(PlaylistChoice(1, "A", 1))).isEqualTo("1 song")
        assertThat(AddToPlaylist.supporting(PlaylistChoice(1, "A", 12))).isEqualTo("12 songs")
    }
}
