package dev.trackforge.player.feature.folders

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.SongAvailability
import dev.trackforge.player.core.data.folders.FolderTree
import dev.trackforge.player.core.data.playback.PlaybackContext
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class FolderBrowseState(
    val folders: List<Folder> = emptyList(),
    val songs: List<Song> = emptyList(),
    /** §5 R5-05: songs whose root is unreachable — listed, greyed, skipped at prepare. */
    val unavailableSongIds: Set<Long> = emptySet(),
)

@HiltViewModel
class FolderBrowseViewModel @Inject constructor(
    library: LibraryRepository,
    privacy: PrivacyController,
    private val playback: PlaybackController,
) : ViewModel() {
    val state = combine(library.observeAllFolders(), library.observeAllSongs(), library.observeRoots(), privacy.state) {
        folders, songs, roots, privacyState ->
        val rootIds = roots.filter { it.enabled && it.type == RootType.MAIN }.map { it.id }.toSet()
        val visibleSongs = PrivacyFilter.visibleSongs(songs, folders, privacyState.revealed)
        val visibleFolders = PrivacyFilter.visibleFolders(folders, privacyState.revealed).filter { it.rootId in rootIds }
        // Empty/stale folder rows (kept for rules or missing songs) are hidden from browse.
        FolderBrowseState(
            folders = FolderTree.populated(visibleFolders, visibleSongs),
            songs = visibleSongs,
            unavailableSongIds = SongAvailability.unavailableSongIds(
                visibleSongs,
                SongAvailability.unavailableRootIds(roots),
                folders,
            ),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FolderBrowseState())

    fun play(songId: Long, ids: List<Long>) {
        playback.playSong(songId, contextType = PlaybackContext.LIST, contextId = PlaybackContext.encodeList(ids))
    }
}

/** Playable folder navigation; configuring sources is a separate destination. */
@Composable
fun FolderBrowseScreen(onManageFolders: () -> Unit, viewModel: FolderBrowseViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selected = state.folders.firstOrNull { it.id == selectedId }
    fun back() { selectedId = selected?.parentId }
    BackHandler(enabled = selectedId != null, onBack = ::back)
    val visibleIds = state.folders.map { it.id }.toSet()
    val children = state.folders.filter {
        if (selected == null) it.parentId == null || it.parentId !in visibleIds else it.parentId == selected.id
    }.sortedBy { it.relPath.lowercase() }
    val songs = if (selected == null) emptyList() else state.songs.filter { it.folderId == selected.id }
    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = onManageFolders) { Text("Manage music folders") }
        if (selectedId != null) TextButton(onClick = ::back) { Text("Back to parent folder") }
        selected?.let { Text(it.relPath.ifBlank { "Music folder" }, modifier = Modifier.padding(16.dp)) }
        if (children.isEmpty() && songs.isEmpty()) {
            Text("No music here. Add a folder or check your library scan.", modifier = Modifier.padding(16.dp))
            Button(onClick = onManageFolders, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Add music folder") }
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(children, key = { "folder-${it.id}" }) { folder ->
                ListItem(headlineContent = { Text(folder.relPath.substringAfterLast('/').ifBlank { "Music folder" }) },
                    supportingContent = { Text("Open folder") },
                    modifier = Modifier.clickable { selectedId = folder.id })
            }
            items(songs, key = { "song-${it.id}" }) { song ->
                // §5 R5-05: an unreachable root's songs stay listed but greyed.
                val unavailable = song.id in state.unavailableSongIds
                ListItem(headlineContent = { Text(song.title ?: song.fileName) },
                    supportingContent = { Text(if (unavailable) "Storage not available" else song.artist ?: "Unknown artist") },
                    modifier = Modifier
                        .alpha(if (unavailable) 0.38f else 1f)
                        .clickable { viewModel.play(song.id, songs.map { it.id }) })
            }
        }
    }
}