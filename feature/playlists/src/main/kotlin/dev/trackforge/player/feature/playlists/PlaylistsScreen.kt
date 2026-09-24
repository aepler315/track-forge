package dev.trackforge.player.feature.playlists

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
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

/** Playlists tab (§18.1): list, create/rename/delete, item play, play-all, m3u8 SAF import/export. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(viewModel: PlaylistsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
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
    if (selected != null) {
        PlaylistDetail(
            playlist = selected,
            items = uiState.items,
            onBack = viewModel::close,
            onRename = viewModel::rename,
            onDelete = viewModel::deleteSelected,
            onPlayAll = viewModel::playAll,
            onAddNowPlaying = viewModel::addNowPlaying,
            onPlayItem = viewModel::playItem,
            onRemoveItem = viewModel::removeItem,
            onExport = { exportLauncher.launch(viewModel.exportFileName()) },
        )
    } else {
        PlaylistList(
            playlists = uiState.playlists,
            onOpen = viewModel::open,
            onCreate = viewModel::create,
            onImport = { importLauncher.launch(M3u8Format.OPEN_MIME_TYPES) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistList(
    playlists: List<Playlist>,
    onOpen: (Long) -> Unit,
    onCreate: (String) -> Unit,
    onImport: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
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
                keyboardActions = KeyboardActions(onDone = { onConfirm(name) }),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text("Create") }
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
    onAddNowPlaying: () -> Unit,
    onPlayItem: (Long) -> Unit,
    onRemoveItem: (Long) -> Unit,
    onExport: () -> Unit,
) {
    var draft by remember(playlist.id, playlist.name) { mutableStateOf(playlist.name) }
    Scaffold(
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
                    IconButton(onClick = onExport) {
                        Icon(Icons.Filled.FileDownload, contentDescription = "Export m3u8")
                    }
                    IconButton(onClick = onAddNowPlaying) {
                        Icon(Icons.Filled.Add, contentDescription = "Add now playing")
                    }
                    IconButton(onClick = onDelete) {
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
                    onRename(it)
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                label = { Text("Name") },
                singleLine = true,
            )
            if (items.isEmpty()) {
                Text(
                    text = "Empty playlist — add the song that's playing.",
                    modifier = Modifier.padding(16.dp),
                )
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
