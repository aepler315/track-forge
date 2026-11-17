package dev.trackforge.player.core.ui

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §18.2 [R18.2-06] multi-select helper (BN-443). */
class SelectionStateTest {

    @Test
    fun `toggle enters and leaves the mode`() {
        val one = SelectionState.NONE.toggle(5)
        assertThat(one.active).isTrue()
        assertThat(one.count).isEqualTo(1)
        assertThat(5L in one).isTrue()
        val none = one.toggle(5)
        assertThat(none.active).isFalse()
        assertThat(none).isEqualTo(SelectionState.NONE)
    }

    @Test
    fun `selection keeps tap order`() {
        val s = SelectionState.NONE.toggle(3).toggle(1).toggle(2)
        assertThat(s.ids).containsExactly(3L, 1L, 2L).inOrder()
        assertThat(s.inListOrder(listOf(1, 2, 3, 4))).containsExactly(1L, 2L, 3L).inOrder()
    }

    @Test
    fun `select all adds every visible id once, existing first`() {
        val s = SelectionState.NONE.toggle(4).selectAll(listOf(1, 2, 3, 4))
        assertThat(s.ids).containsExactly(4L, 1L, 2L, 3L).inOrder()
        assertThat(s.allSelected(listOf(1, 2, 3, 4))).isTrue()
        assertThat(s.allSelected(listOf(1, 2, 3, 4, 5))).isFalse()
        assertThat(SelectionState.NONE.allSelected(emptyList())).isFalse()
    }

    @Test
    fun `retain drops ids that left the list, clear empties`() {
        val s = SelectionState(listOf(1, 2, 3)).retainVisible(listOf(3, 1, 9))
        assertThat(s.ids).containsExactly(1L, 3L).inOrder()
        assertThat(s.clear().active).isFalse()
    }

    @Test
    fun `bulk actions - Remove only in playlists`() {
        assertThat(BulkAction.forList(inPlaylist = false))
            .containsExactly(BulkAction.Play, BulkAction.PlayNext, BulkAction.AddToQueue, BulkAction.AddToPlaylist).inOrder()
        assertThat(BulkAction.forList(inPlaylist = true)).contains(BulkAction.Remove)
    }

    @Test
    fun `sheet labels`() {
        assertThat(addToPlaylistTitle(1)).isEqualTo("Add to playlist")
        assertThat(addToPlaylistTitle(3)).isEqualTo("Add 3 songs to playlist")
        assertThat(songCountLabel(1)).isEqualTo("1 song")
        assertThat(songCountLabel(0)).isEqualTo("0 songs")
    }
}
