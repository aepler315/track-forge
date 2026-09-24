package dev.trackforge.player.feature.browse

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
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

/** Albums tab (§18.1/§18.2): list → album page with disc groupings. */
@Composable
fun AlbumsScreen(viewModel: AlbumsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val page = uiState.page
    if (page != null) {
        AlbumPageScreen(
            page = page,
            onBack = viewModel::close,
            onPlay = { viewModel.playIds(page.songIds) },
            onShuffle = { viewModel.playIds(page.songIds, shuffled = true) },
            onPlaySong = viewModel::playSong,
        )
    } else {
        AlbumList(
            uiState = uiState,
            onCycleSort = viewModel::cycleSort,
            onOpen = viewModel::open,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumList(
    uiState: AlbumsUiState,
    onCycleSort: () -> Unit,
    onOpen: (AlbumKey) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Albums") },
                actions = {
                    TextButton(onClick = onCycleSort) { Text(uiState.sort.label) }
                },
            )
        },
    ) { padding ->
        if (uiState.albums.isEmpty()) {
            Text(
                text = "No albums yet — add a folder and scan.",
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(uiState.albums, key = { "${it.key.folderId}\u0000${it.key.title}" }) { album ->
                    AlbumRowItem(album = album, onOpen = { onOpen(album.key) })
                }
            }
        }
    }
}
