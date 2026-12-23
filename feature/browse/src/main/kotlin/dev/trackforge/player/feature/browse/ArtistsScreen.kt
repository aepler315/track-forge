package dev.trackforge.player.feature.browse

import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.ArtistPage
import dev.trackforge.player.core.data.browse.ArtistSort
import dev.trackforge.player.core.ui.AdaptiveListDetail
import dev.trackforge.player.core.ui.EmptyDetailHint

/**
 * Artists view (§18.1/§18.2): list → artist page (albums + loose files) → album page. On
 * medium/expanded widths the artist list stays beside the detail, which shows the artist page or
 * an album opened from it (§18.0a [R18.0a-02]). Selection is saved in SavedStateHandle
 * (§18.0a [R18.0a-04]); Back walks album → artist page → list (§18.0b [R18.0b-04]).
 */
@Composable
fun ArtistsScreen(viewModel: ArtistsViewModel = hiltViewModel(), onAddMusic: () -> Unit = {}) {
    val uiState by viewModel.uiState.collectAsState()
    val album = uiState.album
    val page = uiState.page
    BackHandler(enabled = album != null || page != null, onBack = viewModel::back)
    AdaptiveListDetail(
        // Common supertype Any: the detail renders whichever page it is given, so the page that is
        // animating out after Back still has its content.
        selection = album ?: page as Any?,
        list = {
            ArtistList(
                uiState = uiState,
                onSort = viewModel::setSort,
                onOpen = viewModel::openArtist,
                onAddMusic = onAddMusic,
            )
        },
        detail = { shown ->
            when (shown) {
                is AlbumPage -> AlbumPageScreen(
                    page = shown,
                    onBack = viewModel::back,
                    onPlay = { viewModel.playIds(shown.songIds) },
                    onShuffle = { viewModel.playIds(shown.songIds, shuffled = true) },
                    onPlaySong = viewModel::playSong,
                )
                is ArtistPage -> ArtistPageScreen(
                    page = shown,
                    onBack = viewModel::back,
                    onPlay = { viewModel.playIds(shown.allSongIds) },
                    onShuffle = { viewModel.playIds(shown.allSongIds, shuffled = true) },
                    onOpenAlbum = viewModel::openAlbum,
                    onPlaySong = viewModel::playSong,
                )
            }
        },
        emptyDetail = { EmptyDetailHint("Select an artist") },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArtistList(
    uiState: ArtistsUiState,
    onSort: (ArtistSort) -> Unit,
    onOpen: (String) -> Unit,
    onAddMusic: () -> Unit,
) {
    var sortOpen by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Artists") },
                actions = {
                    Box {
                        TextButton(onClick = { sortOpen = true }) { Text("Sort: ${uiState.sort.label}") }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                            ArtistSort.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(if (option == uiState.sort) "✓ ${option.label}" else option.label) },
                                    onClick = { onSort(option); sortOpen = false })
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.artists.isEmpty()) {
            Column(modifier = Modifier.padding(padding).padding(16.dp)) {
                Text("No artists yet. Add a music folder to get started.")
                Button(onClick = onAddMusic) { Text("Add music folder") }
            }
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
