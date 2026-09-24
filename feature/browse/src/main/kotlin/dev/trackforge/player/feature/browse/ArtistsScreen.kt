package dev.trackforge.player.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.ArtistPage

/** Artists tab (§18.1/§18.2): list → artist page (albums + loose files) → album page. */
@Composable
fun ArtistsScreen(viewModel: ArtistsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val album = uiState.album
    val page = uiState.page
    when {
        album != null -> AlbumPageScreen(
            page = album,
            onBack = viewModel::back,
            onPlay = { viewModel.playIds(album.songIds) },
            onShuffle = { viewModel.playIds(album.songIds, shuffled = true) },
            onPlaySong = viewModel::playSong,
        )
        page != null -> ArtistPageScreen(
            page = page,
            onBack = viewModel::back,
            onPlay = { viewModel.playIds(page.allSongIds) },
            onShuffle = { viewModel.playIds(page.allSongIds, shuffled = true) },
            onOpenAlbum = viewModel::openAlbum,
            onPlaySong = viewModel::playSong,
        )
        else -> ArtistList(
            uiState = uiState,
            onCycleSort = viewModel::cycleSort,
            onOpen = viewModel::openArtist,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtistList(
    uiState: ArtistsUiState,
    onCycleSort: () -> Unit,
    onOpen: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Artists") },
                actions = {
                    TextButton(onClick = onCycleSort) { Text(uiState.sort.label) }
                },
            )
        },
    ) { padding ->
        if (uiState.artists.isEmpty()) {
            Text(
                text = "No artists yet — add a folder and scan.",
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(uiState.artists, key = { it.name.lowercase() }) { artist ->
                    val albums = if (artist.albumCount == 1) "1 album" else "${artist.albumCount} albums"
                    val songs = if (artist.songCount == 1) "1 song" else "${artist.songCount} songs"
                    ListItem(
                        headlineContent = { Text(artist.name) },
                        supportingContent = { Text("$albums · $songs") },
                        modifier = Modifier.clickable { onOpen(artist.name) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtistPageScreen(
    page: ArtistPage,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onOpenAlbum: (AlbumKey) -> Unit,
    onPlaySong: (Long) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val enabled = page.allSongIds.isNotEmpty()
                    IconButton(onClick = onPlay, enabled = enabled) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play artist")
                    }
                    IconButton(onClick = onShuffle, enabled = enabled) {
                        Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle artist")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (page.albums.isNotEmpty()) {
                item { Text(text = "Albums", modifier = Modifier.padding(16.dp)) }
                items(page.albums, key = { "${it.key.folderId}\u0000${it.key.title}" }) { album ->
                    AlbumRowItem(album = album, onOpen = { onOpenAlbum(album.key) })
                }
            }
            if (page.looseSongs.isNotEmpty()) {
                item { Text(text = "Songs", modifier = Modifier.padding(16.dp)) }
                items(page.looseSongs, key = { it.id }) { song ->
                    TrackRow(song = song, showArtist = false, onPlay = onPlaySong)
                }
            }
        }
    }
}
