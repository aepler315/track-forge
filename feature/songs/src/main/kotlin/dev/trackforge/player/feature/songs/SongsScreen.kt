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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.ArtistPage
import dev.trackforge.player.core.data.browse.SongStats
import dev.trackforge.player.core.model.Song

/** Material disabled-content emphasis for greyed (unavailable) rows. */
private const val UNAVAILABLE_ALPHA = 0.38f

/** Songs tab: search, tap to play, long-press → §18.3 song menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongsScreen(
    viewModel: SongsViewModel = hiltViewModel(),
    onAddMusic: () -> Unit = {},
    onPractice: () -> Unit = {},
    showSearch: Boolean = true,
    focusSearch: Boolean = false,
) {
    val uiState by viewModel.uiState.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    var menuSong by remember { mutableStateOf<Song?>(null) }
    // §18.0a [R18.0a-04]: an open tag editor survives rotation, fold/unfold and resize.
    var editingSongId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editing = editingSongId
    BackHandler(enabled = uiState.detailTitle != null && editing == null, onBack = viewModel::closeSearchDetail)
    BackHandler(enabled = editing != null) { editingSongId = null }
    if (editing != null) {
        TagEditorScreen(songId = editing, onDone = { editingSongId = null })
        return
    }

    Scaffold { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            val resultsScroll = rememberLazyListState()
            val detailScroll = rememberLazyListState()
            val searchFocus = remember { FocusRequester() }
            LaunchedEffect(focusSearch, uiState.detailTitle) {
                if (focusSearch && showSearch && uiState.detailTitle == null) searchFocus.requestFocus()
            }
            if (showSearch && uiState.detailTitle == null) OutlinedTextField(
                value = uiState.query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(16.dp).focusRequester(searchFocus),
                label = { Text("Search music") },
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

            // Each destination owns its search query. A hidden filter must never affect Library.
            LaunchedEffect(showSearch) { if (!showSearch) viewModel.onQueryChange("") }

            if (uiState.detailTitle != null) {
                TextButton(onClick = viewModel::closeSearchDetail) { Text("Back to search results") }
                Text(uiState.detailTitle.orEmpty(), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = 16.dp))
                TextButton(onClick = { viewModel.playIds(uiState.songs.map { it.id }, false) }, enabled = uiState.songs.isNotEmpty()) {
                    Text("Play all")
                }
            }
            if (uiState.isLoading) {
                Text("Searching…", modifier = Modifier.padding(16.dp))
            } else if (uiState.songs.isEmpty() && (uiState.detailTitle != null ||
                (uiState.groups.artists.isEmpty() && uiState.groups.albums.isEmpty()))) {
                val message = if (uiState.isSearching) {
                    if (uiState.detailTitle != null) "No visible songs here." else "No music matches \"${uiState.query}\"."
                } else {
                    "No songs yet — add a folder and scan."
                }
                Text(text = message, modifier = Modifier.padding(16.dp))
                if (!uiState.isSearching) {
                    Button(onClick = onAddMusic, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text("Add music folder")
                    }
                }
            } else {
                LazyColumn(state = if (uiState.detailTitle == null) resultsScroll else detailScroll, modifier = Modifier.fillMaxSize()) {
                    if (showSearch && uiState.isSearching && uiState.detailTitle == null) {
                        if (uiState.groups.artists.isNotEmpty()) {
                            item(key = "artists-header") { Text("Artists", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp)) }
                            items(uiState.groups.artists, key = { "artist-${it.name}" }) { artist ->
                                ListItem(headlineContent = { Text(artist.name) }, supportingContent = { Text("${artist.songCount} songs") },
                                    modifier = Modifier.clickable { viewModel.openArtistResult(artist.name) })
                            }
                        }
                        if (uiState.groups.albums.isNotEmpty()) {
                            item(key = "albums-header") { Text("Albums", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp)) }
                            items(uiState.groups.albums, key = { "album-${it.key.folderId}-${it.title}" }) { album ->
                                ListItem(headlineContent = { Text(album.title) }, supportingContent = { Text(album.artist) },
                                    modifier = Modifier.clickable { viewModel.openAlbumResult(album.key) })
                            }
                        }
                        if (uiState.songs.isNotEmpty()) {
                            item(key = "songs-header") { Text("Songs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp)) }
                        }
                    }
                    items(uiState.songs, key = { it.id }) { song ->
                        // §5 R5-05: an unreachable root's songs stay listed but greyed.
                        val unavailable = song.id in uiState.unavailableSongIds
                        ListItem(
                            headlineContent = { Text(song.title ?: song.fileName) },
                            supportingContent = {
                                Text(if (unavailable) "Storage not available" else song.artist ?: "Unknown artist")
                            },
                            trailingContent = {
                                IconButton(onClick = { menuSong = song }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "Actions for ${song.title ?: song.fileName}")
                                }
                            },
                            modifier = Modifier
                                .alpha(if (unavailable) UNAVAILABLE_ALPHA else 1f)
                                .combinedClickable(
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
            onPractice = { viewModel.playInContext(song.id); menuSong = null; onPractice() },
            onTrim = { viewModel.setTrim(song.id, it) },
            onPlaySong = viewModel::play,
            onPlayIds = viewModel::playIds,
            onLoadAlbum = { key -> viewModel.albumPage(key) },
            onDeleteFile = { viewModel.deleteFile(song.id) },
            variantAvailability = viewModel::variantAvailability,
            onCreatePlaylist = { name -> viewModel.createPlaylistAndAdd(name, song) },
        )
    }
}
