package dev.trackforge.player.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** One user playlist offered by [AddToPlaylistSheet]. Virtual lists (Favorites, Recently played) are never offered. */
@Immutable
data class PlaylistChoice(
    val id: Long,
    val name: String,
    val songCount: Int,
)

/**
 * §18.2 [R18.2-06] "Add to playlist" sheet, shared by single-song menus and multi-select (batches
 * C1 / C4). Stateless: the caller passes the user playlists and receives [onPick] with the chosen
 * id, [onCreateNew] for "New playlist…" (the caller asks for a name and adds [songCount] songs),
 * and [onDismiss]. BN-443.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    playlists: List<PlaylistChoice>,
    songCount: Int,
    onPick: (playlistId: Long) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = modifier,
    ) {
        Text(
            text = addToPlaylistTitle(songCount),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
            item(key = "new") {
                ListItem(
                    headlineContent = { Text("New playlist…") },
                    leadingContent = { Icon(Icons.Filled.Add, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button, onClick = onCreateNew),
                )
                HorizontalDivider()
            }
            items(playlists, key = { it.id }) { playlist ->
                ListItem(
                    headlineContent = { Text(playlist.name) },
                    supportingContent = { Text(songCountLabel(playlist.songCount)) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null) },
                    modifier = Modifier.clickable(role = Role.Button) { onPick(playlist.id) },
                )
            }
        }
    }
}

/** Sheet title: "Add 3 songs to playlist" / "Add to playlist". */
fun addToPlaylistTitle(songCount: Int): String = when {
    songCount <= 1 -> "Add to playlist"
    else -> "Add $songCount songs to playlist"
}

fun songCountLabel(count: Int): String = if (count == 1) "1 song" else "$count songs"
