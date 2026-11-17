package dev.trackforge.player.feature.playlists

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import dev.trackforge.player.core.model.Song
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.common.M3u8Format
import dev.trackforge.player.core.data.PlaylistItemEntry
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.ui.AdaptiveListDetail
import dev.trackforge.player.core.ui.EmptyDetailHint

/** Playlists tab (§18.1): list, create/rename/delete, item play, play-all, m3u8 SAF import/export. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(viewModel: PlaylistsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val songs by viewModel.availableSongs.collectAsState()
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) viewModel.importFromUri(uri)
    }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(M3u8Format.MIME_TYPE),
    ) { uri: Uri? ->
        if (uri != null) viewModel.exportToUri(uri)
    }
    val selected = uiState.selected
    BackHandler(enabled = selected != null, onBack = viewModel::close)
    // §18.0a [R18.0a-02]: list-detail on medium/expanded. The selection is the ViewModel's
    // SavedStateHandle "playlistId" (§18.0a [R18.0a-04]), driven only through open/close.
    AdaptiveListDetail(
        selection = selected,
        list = {
            PlaylistList(
                playlists = uiState.playlists,
                selectedId = selected?.id,
                onOpen = viewModel::open,
                onCreate = viewModel::create,
                onImport = { importLauncher.launch(M3u8Format.OPEN_MIME_TYPES) },
            )
        },
        detail = { playlist ->
            PlaylistDetail(
                playlist = playlist,
                items = uiState.items,
                onBack = viewModel::close,
                onRename = viewModel::rename,
                onDelete = viewModel::deleteSelected,
                onPlayAll = { viewModel.playAll() },
                onShuffle = { viewModel.playAll(shuffled = true) },
                songs = songs,
                onAddSongs = viewModel::addSongs,
                onPlayItem = viewModel::playItem,
                onRemoveItem = viewModel::removeItem,
                onExport = { exportLauncher.launch(viewModel.exportFileName()) },
            )
        },
        emptyDetail = { EmptyDetailHint("Select a playlist") },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistList(
    playlists: List<Playlist>,
    selectedId: Long?,
    onOpen: (Long) -> Unit,
    onCreate: (String) -> Unit,
    onImport: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Playlists") },
                actions = {
                    IconButton(onClick = onImport) {
                        Icon(Icons.Filled.FileUpload, contentDescription = "Import m3u8")
                    }
                    IconButton(onClick = { creating = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "New playlist")
                    }
                },
            )
        },
    ) { padding ->
        if (playlists.isEmpty()) {
            Text(
                text = "No playlists — tap + to create one.",
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(playlists, key = { it.id }) { playlist ->
                    ListItem(
                        headlineContent = { Text(playlist.name) },
                        colors = if (playlist.id == selectedId) {
                            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        } else {
                            ListItemDefaults.colors()
                        },
                        modifier = Modifier.clickable { onOpen(playlist.id) },
                    )
                }
            }
        }
    }
    if (creating) {
        CreatePlaylistDialog(
            onDismiss = { creating = false },
            onConfirm = { name ->
                creating = false
                onCreate(name)
            },
        )
    }
}

@Composable
private fun CreatePlaylistDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New playlist") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Name") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onConfirm(name.trim()) }),
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name.trim()) }) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistDetail(
    playlist: Playlist,
    items: List<PlaylistItemEntry>,
    onBack: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    songs: List<Song>,
    onAddSongs: suspend (Set<Long>) -> Unit,
    onPlayItem: (Long) -> Unit,
    onRemoveItem: (Long) -> Unit,
    onExport: () -> Unit,
) {
    var draft by rememberSaveable(playlist.id, playlist.name) { mutableStateOf(playlist.name) }
    var addingSongs by rememberSaveable(playlist.id) { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    if (addingSongs) {
        PlaylistSongPicker(songs = songs, onDismiss = { addingSongs = false }, onAdd = { ids ->
            onAddSongs(ids)
            addingSongs = false
            scope.launch { snackbar.showSnackbar("Songs added to playlist") }
        })
    }
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete playlist?") },
            text = { Text("Delete ${playlist.name}? Your music files will not be deleted.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete playlist") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(playlist.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onPlayAll, enabled = items.any { it.song != null }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play playlist")
                    }
                    IconButton(onClick = onShuffle, enabled = items.any { it.song != null }) {
                        Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle playlist")
                    }
                    IconButton(onClick = onExport) {
                        Icon(Icons.Filled.FileDownload, contentDescription = "Export m3u8")
                    }
                    IconButton(onClick = { addingSongs = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "Add songs")
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete playlist")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                label = { Text("Name") },
                singleLine = true,
            )
            if (draft != playlist.name) {
                Row(modifier = Modifier.padding(horizontal = 16.dp)) {
                    TextButton(enabled = draft.isNotBlank(), onClick = { onRename(draft.trim()) }) { Text("Save name") }
                    TextButton(onClick = { draft = playlist.name }) { Text("Cancel") }
                }
            }
            if (items.isEmpty()) {
                Text(
                    text = "This playlist is empty. Choose songs from your library.",
                    modifier = Modifier.padding(16.dp),
                )
                Button(onClick = { addingSongs = true }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Add songs") }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(items, key = { it.item.id }) { entry ->
                        val song = entry.song
                        ListItem(
                            headlineContent = {
                                Text(song?.title ?: song?.fileName ?: entry.item.relPath)
                            },
                            supportingContent = {
                                Text(
                                    if (song == null) "Missing — ${entry.item.relPath}"
                                    else (song.artist ?: "Unknown artist"),
                                )
                            },
                            trailingContent = {
                                IconButton(onClick = { onRemoveItem(entry.item.id) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Remove")
                                }
                            },
                            modifier = if (song != null) {
                                Modifier.clickable { onPlayItem(song.id) }
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistSongPicker(songs: List<Song>, onDismiss: () -> Unit, onAdd: suspend (Set<Long>) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(longArrayOf()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val visible = songs.filter { song ->
        query.isBlank() || "${song.title.orEmpty()} ${song.fileName} ${song.artist.orEmpty()}".contains(query, ignoreCase = true)
    }
    val eligible = selected.toSet().intersect(songs.map { it.id }.toSet())
    fun toggle(id: Long) { selected = (if (id in selected) selected.filterNot { it == id } else selected.toList() + id).toLongArray() }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Add songs") },
        text = {
            Column {
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Find songs") }, singleLine = true)
                error?.let { Text(it) }
                if (visible.isEmpty()) Text(if (songs.isEmpty()) "Add a music folder to populate your library." else "No songs match your search.")
                if (selected.size != eligible.size) Text("Some selected songs are no longer available and will not be added.")
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(visible, key = { it.id }) { song ->
                        ListItem(headlineContent = { Text(song.title ?: song.fileName) },
                            supportingContent = { Text(song.artist ?: "Unknown artist") },
                            leadingContent = { Checkbox(checked = song.id in selected, enabled = !saving, onCheckedChange = { toggle(song.id) }) },
                            modifier = Modifier.clickable(enabled = !saving) { toggle(song.id) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = eligible.isNotEmpty() && !saving, onClick = {
                saving = true
                error = null
                scope.launch {
                    try { onAdd(eligible) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = "Could not add songs. Check your selection and try again." }
                    finally { saving = false }
                }
            }) { Text(if (saving) "Adding…" else "Add ${eligible.size} songs") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") } },
    )
}
