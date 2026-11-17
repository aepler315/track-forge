package dev.trackforge.player.core.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * §18.2 [R18.2-06] multi-select, shared by Songs, Album, Artist, Playlist and Search lists
 * (batch C1 / C4 wire it in). BN-443.
 *
 * [SelectionState] is an immutable value: screens hold it in their UI state (or `rememberSaveable`
 * via [ids]) and replace it on every change, so the helper itself keeps no state. Ids are the
 * list's own row keys (songId, or playlist item id in a playlist, where duplicates are distinct
 * rows). Selection order is kept, so bulk Play / Add to queue follow the order the user tapped.
 */
@Immutable
data class SelectionState(val ids: List<Long> = emptyList()) {

    /** Multi-select is active while anything is selected; clearing the last item leaves the mode. */
    val active: Boolean get() = ids.isNotEmpty()
    val count: Int get() = ids.size

    operator fun contains(id: Long): Boolean = id in ids

    /** Long-press enters the mode with [id] selected; a tap while active toggles. */
    fun toggle(id: Long): SelectionState = if (id in ids) SelectionState(ids - id) else SelectionState(ids + id)

    /** Select all: every visible id, keeping the already selected ones first. */
    fun selectAll(visibleIds: List<Long>): SelectionState =
        SelectionState((ids + visibleIds.filterNot { it in ids }).distinct())

    fun allSelected(visibleIds: List<Long>): Boolean = visibleIds.isNotEmpty() && visibleIds.all { it in ids }

    /** Drops ids no longer in the list (after a filter change, a delete or a rescan). */
    fun retainVisible(visibleIds: Collection<Long>): SelectionState {
        val keep = visibleIds.toHashSet()
        return SelectionState(ids.filter { it in keep })
    }

    /** Selected ids in list order (for a playlist Remove, or when list order should win). */
    fun inListOrder(visibleIds: List<Long>): List<Long> = visibleIds.filter { it in ids }

    fun clear(): SelectionState = NONE

    companion object {
        val NONE = SelectionState()
    }
}

/** §18.2 R18.2-06 bulk actions. [Remove] exists only in playlists. */
enum class BulkAction(val label: String) {
    Play("Play"),
    PlayNext("Play next"),
    AddToQueue("Add to queue"),
    AddToPlaylist("Add to playlist"),
    Remove("Remove from playlist"),
    ;

    companion object {
        /** Actions offered for a list; [inPlaylist] adds Remove. */
        fun forList(inPlaylist: Boolean): List<BulkAction> =
            if (inPlaylist) entries else entries.filter { it != Remove }
    }
}

/**
 * The selection top bar: close (clears), the selected count, Select all and the bulk actions.
 * Stateless: the caller owns [state] and applies [onAction] / [onSelectAll] / [onClose].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(
    state: SelectionState,
    visibleIds: List<Long>,
    actions: List<BulkAction>,
    onAction: (BulkAction, List<Long>) -> Unit,
    onSelectAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val countText = "${state.count} selected"
    TopAppBar(
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Exit selection") }
        },
        title = { Text(countText, modifier = Modifier.semantics { contentDescription = countText }) },
        actions = {
            Row {
                if (!state.allSelected(visibleIds)) {
                    IconButton(onClick = onSelectAll) { Icon(Icons.Filled.SelectAll, contentDescription = "Select all") }
                }
                for (action in actions) {
                    IconButton(onClick = { onAction(action, state.ids) }, enabled = state.active) {
                        Icon(iconFor(action), contentDescription = action.label)
                    }
                }
            }
        },
    )
}

private fun iconFor(action: BulkAction): ImageVector = when (action) {
    BulkAction.Play -> Icons.Filled.PlayArrow
    BulkAction.PlayNext -> Icons.Filled.SkipNext
    BulkAction.AddToQueue -> Icons.AutoMirrored.Filled.QueueMusic
    BulkAction.AddToPlaylist -> Icons.AutoMirrored.Filled.PlaylistAdd
    BulkAction.Remove -> Icons.Filled.Delete
}
