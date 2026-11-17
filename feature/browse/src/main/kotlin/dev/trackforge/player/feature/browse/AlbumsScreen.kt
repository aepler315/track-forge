package dev.trackforge.player.feature.browse

import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.AlbumSort
import dev.trackforge.player.core.ui.AdaptiveListDetail
import dev.trackforge.player.core.ui.EmptyDetailHint

/**
 * Albums view (§18.1/§18.2): list → album page with disc groupings. On medium/expanded widths the
 * list and the album page show side by side (§18.0a [R18.0a-02]); the selection lives in the
 * ViewModel's SavedStateHandle (§18.0a [R18.0a-04]) and Back closes the detail first
 * (§18.0b [R18.0b-04]).
 */
@Composable
fun AlbumsScreen(viewModel: AlbumsViewModel = hiltViewModel(), onAddMusic: () -> Unit = {}) {
    val uiState by viewModel.uiState.collectAsState()
    val page = uiState.page
    BackHandler(enabled = page != null, onBack = viewModel::close)
    AdaptiveListDetail(
        selection = page,
        list = {
            AlbumList(
                uiState = uiState,
                onSort = viewModel::setSort,
                onOpen = viewModel::open,
                onAddMusic = onAddMusic,
            )
        },
        detail = { album ->
            AlbumPageScreen(
                page = album,
                onBack = viewModel::close,
                onPlay = { viewModel.playIds(album.songIds) },
                onShuffle = { viewModel.playIds(album.songIds, shuffled = true) },
                onPlaySong = viewModel::playSong,
            )
        },
        emptyDetail = { EmptyDetailHint("Select an album") },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumList(
    uiState: AlbumsUiState,
    onSort: (AlbumSort) -> Unit,
    onOpen: (AlbumKey) -> Unit,
    onAddMusic: () -> Unit,
) {
    var sortOpen by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Albums") },
                actions = {
                    Box {
                        TextButton(onClick = { sortOpen = true }) { Text("Sort: ${uiState.sort.label}") }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                            AlbumSort.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(if (option == uiState.sort) "✓ ${option.label}" else option.label) },
                                    onClick = { onSort(option); sortOpen = false })
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.albums.isEmpty()) {
            Column(modifier = Modifier.padding(padding).padding(16.dp)) {
                Text("No albums yet. Add a music folder to get started.")
                Button(onClick = onAddMusic) { Text("Add music folder") }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(uiState.albums, key = { "${it.key.folderId}\u0000${it.key.title}" }) { album ->
                    AlbumRowItem(album = album, onOpen = { onOpen(album.key) })
                }
            }
        }
    }
}
