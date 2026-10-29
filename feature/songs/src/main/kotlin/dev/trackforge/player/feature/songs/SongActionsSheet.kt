package dev.trackforge.player.feature.songs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.ArtistPage
import dev.trackforge.player.core.data.browse.SongDelete
import dev.trackforge.player.core.data.browse.SongInfo
import dev.trackforge.player.core.data.browse.SongStats
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode
import java.util.Locale
import kotlin.math.roundToInt

/** §18.3 song long-press menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionsSheet(
    song: Song,
    playlists: List<Playlist>,
    artistPage: ArtistPage?,
    albumPage: AlbumPage?,
    stats: SongStats.Summary,
    trimDb: Float,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: (Long) -> Unit,
    onPlayVariant: (VariantMode) -> Unit,
    onEditTags: () -> Unit,
    onPractice: () -> Unit,
    onTrim: (Float) -> Unit,
    onPlaySong: (Long) -> Unit,
    onPlayIds: (List<Long>, Boolean) -> Unit,
    onLoadAlbum: suspend (dev.trackforge.player.core.data.browse.AlbumKey) -> AlbumPage?,
    onDeleteFile: () -> Unit,
    variantAvailability: suspend (Long) -> Pair<Boolean, Boolean>,
    onCreatePlaylist: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(SongMenuPage.Root) }
    var confirmDelete by remember { mutableStateOf(false) }
    var hasInst by remember { mutableStateOf(false) }
    var hasStems by remember { mutableStateOf(false) }
    var openedAlbum by remember { mutableStateOf<AlbumPage?>(null) }
    var creatingPlaylist by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    LaunchedEffect(song.id) {
        val (inst, stems) = variantAvailability(song.id)
        hasInst = inst
        hasStems = stems
        page = SongMenuPage.Root
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            Text(
                song.title ?: song.fileName,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (page != SongMenuPage.Root) {
                TextButton(onClick = { page = SongMenuPage.Root }) { Text("Back to song actions") }
            }
            when (page) {
                SongMenuPage.Root -> {
                    MenuRow("Play next") { onPlayNext(); onDismiss() }
                    MenuRow("Add to queue") { onAddToQueue(); onDismiss() }
                    MenuRow("Add to playlist") { page = SongMenuPage.Playlists }
                    MenuRow("Go to artist") { page = SongMenuPage.Artist }
                    MenuRow("Go to album", enabled = albumPage != null) {
                        openedAlbum = albumPage
                        page = SongMenuPage.Album
                    }
                    MenuRow("Variants…") { page = SongMenuPage.Variants }
                    MenuRow("Practice this song") { onPractice(); onDismiss() }
                    MenuRow("Edit tags") { onEditTags() }
                    MenuRow("Stats") { page = SongMenuPage.Stats }
                    MenuRow("Gain trim") { page = SongMenuPage.GainTrim }
                    MenuRow("Info") { page = SongMenuPage.Info }
                    MenuRow("Delete file", enabled = SongDelete.canDeleteFile(song)) {
                        confirmDelete = true
                    }
                }
                SongMenuPage.Playlists -> {
                    MenuRow("New playlist…") { creatingPlaylist = true }
                    if (playlists.isEmpty()) {
                        Text(
                            "No playlists yet.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        playlists.forEach { list ->
                            MenuRow(list.name) {
                                onAddToPlaylist(list.id)
                                onDismiss()
                            }
                        }
                    }
                }
                SongMenuPage.Artist -> {
                    val pageData = artistPage
                    if (pageData == null) {
                        Text("No artist page.", modifier = Modifier.padding(16.dp))
                    } else {
                        MenuRow("Play all") {
                            onPlayIds(pageData.allSongIds, false)
                            onDismiss()
                        }
                        pageData.albums.forEach { album ->
                            MenuRow(album.title) {
                                scope.launch {
                                    openedAlbum = onLoadAlbum(album.key)
                                    page = SongMenuPage.Album
                                }
                            }
                        }
                        pageData.looseSongs.forEach { track ->
                            MenuRow(track.title ?: track.fileName) {
                                onPlaySong(track.id)
                                onDismiss()
                            }
                        }
                    }
                }
                SongMenuPage.Album -> {
                    val pageData = openedAlbum ?: albumPage
                    if (pageData == null) {
                        Text("No album page.", modifier = Modifier.padding(16.dp))
                    } else {
                        Text(
                            pageData.title,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        MenuRow("Play album") {
                            onPlayIds(pageData.songIds, false)
                            onDismiss()
                        }
                        pageData.discs.forEach { disc ->
                            disc.tracks.forEach { track ->
                                MenuRow(track.title ?: track.fileName) {
                                    onPlaySong(track.id)
                                    onDismiss()
                                }
                            }
                        }
                    }
                }
                SongMenuPage.Variants -> {
                    MenuRow("Main") { onPlayVariant(VariantMode.MAIN); onDismiss() }
                    MenuRow("Instrumental", enabled = hasInst) {
                        onPlayVariant(VariantMode.INST)
                        onDismiss()
                    }
                    MenuRow("Stems", enabled = hasStems) {
                        onPlayVariant(VariantMode.STEMS)
                        onDismiss()
                    }
                }
                SongMenuPage.Stats -> {
                    SongStats.rows(stats).forEach { (label, value) ->
                        ListItem(
                            headlineContent = { Text(label) },
                            supportingContent = { Text(value) },
                        )
                    }
                }
                SongMenuPage.GainTrim -> {
                    Text(
                        text = String.format(Locale.US, "Trim %+.1f dB", trimDb),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    Slider(
                        value = trimDb,
                        onValueChange = { onTrim((it * 10f).roundToInt() / 10f) },
                        valueRange = -15f..15f,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                SongMenuPage.Info -> {
                    SongInfo.rows(song).forEach { (label, value) ->
                        ListItem(
                            headlineContent = { Text(label) },
                            supportingContent = { Text(value) },
                        )
                    }
                }
            }
        }
    }
    if (creatingPlaylist) {
        AlertDialog(
            onDismissRequest = { creatingPlaylist = false },
            title = { Text("New playlist") },
            text = {
                OutlinedTextField(value = playlistName, onValueChange = { playlistName = it },
                    label = { Text("Playlist name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = playlistName.isNotBlank(), onClick = {
                    onCreatePlaylist(playlistName.trim())
                    creatingPlaylist = false
                    onDismiss()
                }) { Text("Create and add song") }
            },
            dismissButton = { TextButton(onClick = { creatingPlaylist = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete file") },
            text = { Text(SongDelete.confirmMessage(song)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDeleteFile()
                        onDismiss()
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun MenuRow(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(
                title,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
            )
        },
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

private enum class SongMenuPage { Root, Playlists, Artist, Album, Variants, Stats, GainTrim, Info }
