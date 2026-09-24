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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.data.browse.AlbumPage
import dev.trackforge.player.core.data.browse.AlbumRow
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.model.Song

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlbumPageScreen(
    page: AlbumPage,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onPlaySong: (Long) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val enabled = page.songIds.isNotEmpty()
                    IconButton(onClick = onPlay, enabled = enabled) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play album")
                    }
                    IconButton(onClick = onShuffle, enabled = enabled) {
                        Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle album")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    text = listOfNotNull(page.artist, page.year?.toString()).joinToString(" · "),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            page.discs.forEach { disc ->
                disc.discNo?.let { no ->
                    item(key = "disc-$no") {
                        Text(
                            text = "Disc $no",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                items(disc.tracks, key = { it.id }) { song ->
                    TrackRow(song = song, showArtist = page.showPerTrackArtist, onPlay = onPlaySong)
                }
            }
        }
    }
}

@Composable
internal fun AlbumRowItem(album: AlbumRow, onOpen: () -> Unit) {
    val meta = buildList {
        add(album.artist)
        album.year?.let { add(it.toString()) }
        add(if (album.songCount == 1) "1 song" else "${album.songCount} songs")
    }.joinToString(" · ")
    ListItem(
        headlineContent = { Text(album.title) },
        supportingContent = { Text(meta) },
        modifier = Modifier.clickable(onClick = onOpen),
    )
}

@Composable
internal fun TrackRow(song: Song, showArtist: Boolean, onPlay: (Long) -> Unit) {
    ListItem(
        headlineContent = { Text(song.title ?: song.fileName) },
        supportingContent = if (showArtist) {
            { Text(song.artist ?: LibraryBrowse.UNKNOWN_ARTIST) }
        } else {
            null
        },
        modifier = Modifier.clickable { onPlay(song.id) },
    )
}
