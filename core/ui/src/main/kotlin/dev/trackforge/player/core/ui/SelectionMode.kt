package dev.trackforge.player.core.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/**
 * Multi-select state for the Songs, Album, Artist, Playlist and Search lists [R18.2-06]. It is a
 * plain immutable value: a screen keeps one in its ViewModel or in `rememberSaveable` (as the
 * key list) and replaces it on each change, so selection survives recreation [R18.0a-04].
 *
 * [K] is the list's stable item key: a songId, or a playlist item id where the same song may
 * appear twice.
 */
@Immutable
data class SelectionState<K>(val selected: Set<K> = emptySet()) {

    /** Selection mode is on while at least one item is selected. */
    val active: Boolean get() = selected.isNotEmpty()

    val count: Int get() = selected.size

    fun isSelected(key: K): Boolean = key in selected

    /** Long-press starts selection with this item; a tap in selection mode toggles it. */
    fun toggle(key: K): SelectionState<K> =
        copy(selected = if (key in selected) selected - key else selected + key)

    fun selectAll(keys: Iterable<K>): SelectionState<K> = copy(selected = selected + keys)

    fun clear(): SelectionState<K> = if (selected.isEmpty()) this else SelectionState()

    /** Drops keys that left the list (a filter changed, a rescan removed rows). */
    fun retain(visible: Collection<K>): SelectionState<K> {
        val visibleSet = visible as? Set<K> ?: visible.toHashSet()
        val kept = selected.filterTo(LinkedHashSet()) { it in visibleSet }
        return if (kept.size == selected.size) this else copy(selected = kept)
    }

    /** True when every one of [total] loaded items is selected. */
    fun allSelected(total: Int): Boolean = total > 0 && selected.size >= total

    /** The selected keys in list order, which is the order bulk actions apply in. */
    fun inListOrder(listKeys: Iterable<K>): List<K> = listKeys.filter { it in selected }
}

/** Bulk actions of [R18.2-06]. */
enum class BulkAction(val label: String) {
    PLAY("Play"),
    PLAY_NEXT("Play next"),
    ADD_TO_QUEUE("Add to queue"),
    ADD_TO_PLAYLIST("Add to playlist"),
    REMOVE("Remove"),
}

object SelectionMode {

    /** Remove is offered in playlists only [R18.2-06]. */
    fun actions(inPlaylist: Boolean): List<BulkAction> =
        if (inPlaylist) BulkAction.entries else BulkAction.entries - BulkAction.REMOVE

    /** Top bar title, which is also what a screen reader announces as the count changes. */
    fun title(count: Int): String = "$count selected"
}

/**
 * Selection-mode top bar [R18.2-06]: the count, a close button, Select all, then the screen's
 * action buttons. Stateless; the caller owns the [SelectionState].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        modifier = modifier,
        title = {
            Text(
                text = SelectionMode.title(count),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Clear selection")
            }
        },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(Icons.Filled.SelectAll, contentDescription = "Select all")
            }
            actions()
        },
    )
}
