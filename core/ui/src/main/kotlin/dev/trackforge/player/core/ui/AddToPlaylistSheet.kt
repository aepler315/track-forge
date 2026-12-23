package dev.trackforge.player.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** One row of [AddToPlaylistSheet]. Kept free of `:core:model` so any feature can build it. */
@Immutable
data class PlaylistChoice(
    val id: Long,
    val name: String,
    val songCount: Int? = null,
)

object AddToPlaylist {

    /** Sheet heading: "Add to playlist" for one song, "Add 3 songs to playlist" for a selection. */
    fun heading(songCount: Int): String =
        if (songCount <= 1) "Add to playlist" else "Add $songCount songs to playlist"

    fun supporting(choice: PlaylistChoice): String? = when (val n = choice.songCount) {
        null -> null
        1 -> "1 song"
        else -> "$n songs"
    }
}

/**
 * "Add to playlist" picker shared by the song menu and multi-select [R18.2-06]: New playlist
 * first, then the user's playlists. Stateless: the caller supplies the list and handles the
 * callbacks (and dismisses the sheet when a pick completes).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistSheet(
    playlists: List<PlaylistChoice>,
    onPick: (PlaylistChoice) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    songCount: Int = 1,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(
                text = AddToPlaylist.heading(songCount),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .semantics { heading() },
            )
            ListItem(
                headlineContent = { Text("New playlist") },
                leadingContent = { Icon(Icons.Filled.Add, contentDescription = null) },
                modifier = Modifier.clickable(role = Role.Button, onClick = onCreateNew),
            )
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxWidth()) {
                items(playlists, key = { it.id }, contentType = { "playlist" }) { choice ->
                    ListItem(
                        headlineContent = { Text(choice.name) },
                        supportingContent = AddToPlaylist.supporting(choice)?.let { text -> { Text(text) } },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null) },
                        modifier = Modifier.clickable(role = Role.Button) { onPick(choice) },
                    )
                }
            }
        }
    }
}
