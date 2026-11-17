package dev.trackforge.player.feature.songs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.ArtistPage
import dev.trackforge.player.core.data.browse.SongStats
import dev.trackforge.player.core.model.Song

/** Songs tab: search, tap to play, long-press → §18.3 song menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongsScreen(viewModel: SongsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var editingSongId by remember { mutableStateOf<Long?>(null) }
    val editing = editingSongId
    if (editing != null) {
        TagEditorScreen(songId = editing, onDone = { editingSongId = null })
        return
    }

    Scaffold { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = uiState.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                label = { Text("Search songs") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
            )

            if (uiState.songs.isEmpty()) {
                val message = if (uiState.isSearching) {
                    "No songs match \"${uiState.query}\"."
                } else {
                    "No songs yet — add a folder and scan."
                }
                Text(text = message, modifier = Modifier.padding(16.dp))
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(uiState.songs, key = { it.id }) { song ->
                        ListItem(
                            headlineContent = { Text(song.title ?: song.fileName) },
                            supportingContent = { Text(song.artist ?: "Unknown artist") },
                            modifier = Modifier.combinedClickable(
                                onClick = { viewModel.play(song.id) },
                                onLongClick = { menuSong = song },
                            ),
                        )
                    }
                }
            }
        }
    }
    val askId by viewModel.askSongId.collectAsState()
    askId?.let { id ->
        val song = uiState.songs.firstOrNull { it.id == id }
        TapChooserSheet(
            title = song?.title ?: song?.fileName ?: "Play",
            onPlayInContext = { viewModel.playInContext(id) },
            onPlayOnly = { viewModel.playOnly(id) },
            onPlayNext = { viewModel.playNext(id) },
            onAddToQueue = { viewModel.addToQueue(id) },
            onDismiss = viewModel::dismissAsk,
        )
    }
    menuSong?.let { song ->
        var artistPage by remember(song.id) { mutableStateOf<ArtistPage?>(null) }
        var albumPage by remember(song.id) { mutableStateOf<AlbumPage?>(null) }
        val stats by remember(song.id) { viewModel.songStats(song.id) }
            .collectAsState(initial = SongStats.Summary())
        val trimDb by remember(song.id) { viewModel.trimDb(song.id) }
            .collectAsState(initial = 0f)
        LaunchedEffect(song.id) {
            artistPage = viewModel.artistPage(song)
            albumPage = viewModel.albumPage(song)
        }
        SongActionsSheet(
            song = song,
            playlists = playlists,
            artistPage = artistPage,
            albumPage = albumPage,
            stats = stats,
            trimDb = trimDb,
            onDismiss = { menuSong = null },
            onPlayNext = { viewModel.playNext(song.id) },
            onAddToQueue = { viewModel.addToQueue(song.id) },
            onAddToPlaylist = { viewModel.addToPlaylist(it, song) },
            onPlayVariant = { viewModel.playVariant(song.id, it) },
            onEditTags = {
                menuSong = null
                editingSongId = song.id
            },
            onPractice = { viewModel.playInContext(song.id) },
            onTrim = { viewModel.setTrim(song.id, it) },
            onPlaySong = viewModel::play,
            onPlayIds = viewModel::playIds,
            onLoadAlbum = { key -> viewModel.albumPage(key) },
            onDeleteFile = { viewModel.deleteFile(song.id) },
            variantAvailability = viewModel::variantAvailability,
        )
    }
}
