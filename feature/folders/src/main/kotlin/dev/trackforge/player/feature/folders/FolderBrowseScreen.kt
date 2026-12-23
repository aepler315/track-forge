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
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import dev.trackforge.player.core.ui.AdaptiveListDetail
import dev.trackforge.player.core.ui.EmptyDetailHint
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

/**
 * Pure tree-level rules of the Folders list-detail, unit-tested in `FolderLevelsTest`.
 *
 * The detail is the selected folder's contents (subfolders, then songs). The list is the level the
 * selected folder sits on (its siblings), or the top level when nothing is selected.
 */
object FolderLevels {
    /** Children of [parentId]; with null, the top level (no parent, or a parent hidden from browse). */
    fun childrenOf(folders: List<Folder>, parentId: Long?): List<Folder> {
        val visibleIds = folders.map { it.id }.toSet()
        return folders.filter {
            if (parentId == null) it.parentId == null || it.parentId !in visibleIds else it.parentId == parentId
        }.sortedBy { it.relPath.lowercase() }
    }

    /** The list pane's level for [selected]: its siblings, or the top level. */
    fun listLevel(folders: List<Folder>, selected: Folder?): List<Folder> {
        return childrenOf(folders, parentOf(folders, selected))
    }

    /** Where Back goes from [selected]: its parent, or null (the top level) if that is hidden. */
    fun parentOf(folders: List<Folder>, selected: Folder?): Long? =
        selected?.parentId?.takeIf { id -> folders.any { it.id == id } }
}

/**
 * Playable folder navigation (§18.2 [R18.2-03]); configuring sources is the separate Music folders
 * destination (§18.1 [R18.1-05]).
 *
 * List-detail (§18.0a [R18.0a-02]) per [FolderLevels]. On compact one pane shows, as before: the
 * top level, or the open folder. Back goes to the parent folder, then to the list
 * (§18.0b [R18.0b-04]); the selection is rememberSaveable (§18.0a [R18.0a-04]).
 */
@Composable
fun FolderBrowseScreen(onManageFolders: () -> Unit, viewModel: FolderBrowseViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val selected = state.folders.firstOrNull { it.id == selectedId }
    fun back() { selectedId = FolderLevels.parentOf(state.folders, selected) }
    // Keyed on the resolved folder: an id that is no longer listed must not swallow a Back.
    BackHandler(enabled = selected != null, onBack = ::back)
    AdaptiveListDetail(
        selection = selected,
        list = {
            FolderList(
                folders = FolderLevels.listLevel(state.folders, selected),
                selectedId = selectedId,
                onOpen = { selectedId = it },
                onManageFolders = onManageFolders,
            )
        },
        detail = { folder ->
            val songs = state.songs.filter { it.folderId == folder.id }
            FolderDetail(
                folder = folder,
                children = FolderLevels.childrenOf(state.folders, folder.id),
                songs = songs,
                unavailableSongIds = state.unavailableSongIds,
                onOpen = { selectedId = it },
                onBack = ::back,
                onPlay = { songId -> viewModel.play(songId, songs.map { it.id }) },
                onManageFolders = onManageFolders,
            )
        },
        emptyDetail = { EmptyDetailHint("Select a folder") },
    )
}

@Composable
private fun FolderList(
    folders: List<Folder>,
    selectedId: Long?,
    onOpen: (Long) -> Unit,
    onManageFolders: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = onManageFolders) { Text("Manage music folders") }
        if (folders.isEmpty()) {
            Text("No music here. Add a folder or check your library scan.", modifier = Modifier.padding(16.dp))
            Button(onClick = onManageFolders, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Add music folder") }
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(folders, key = { "folder-${it.id}" }) { folder ->
                FolderRow(folder = folder, selected = folder.id == selectedId, onOpen = onOpen)
            }
        }
    }
}

@Composable
private fun FolderDetail(
    folder: Folder,
    children: List<Folder>,
    songs: List<Song>,
    unavailableSongIds: Set<Long>,
    onOpen: (Long) -> Unit,
    onBack: () -> Unit,
    onPlay: (Long) -> Unit,
    onManageFolders: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = onBack) { Text("Back to parent folder") }
        Text(folder.relPath.ifBlank { "Music folder" }, modifier = Modifier.padding(16.dp))
        if (children.isEmpty() && songs.isEmpty()) {
            Text("No music here. Add a folder or check your library scan.", modifier = Modifier.padding(16.dp))
            Button(onClick = onManageFolders, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Add music folder") }
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(children, key = { "folder-${it.id}" }) { child ->
                FolderRow(folder = child, selected = false, onOpen = onOpen)
            }
            items(songs, key = { "song-${it.id}" }) { song ->
                // §5 R5-05: an unreachable root's songs stay listed but greyed.
                val unavailable = song.id in unavailableSongIds
                ListItem(
                    headlineContent = { Text(song.title ?: song.fileName) },
                    supportingContent = { Text(if (unavailable) "Storage not available" else song.artist ?: "Unknown artist") },
                    modifier = Modifier
                        .alpha(if (unavailable) 0.38f else 1f)
                        .clickable { onPlay(song.id) },
                )
            }
        }
    }
}

@Composable
private fun FolderRow(folder: Folder, selected: Boolean, onOpen: (Long) -> Unit) {
    ListItem(
        headlineContent = { Text(folder.relPath.substringAfterLast('/').ifBlank { "Music folder" }) },
        supportingContent = { Text("Open folder") },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors()
        },
        modifier = Modifier.clickable { onOpen(folder.id) },
    )
}
