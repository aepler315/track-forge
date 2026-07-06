package dev.trackforge.player.feature.songs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

/** Thin M1 checkpoint: proves the scanner's output is queryable/observable, not the Songs tab (§18.1). */
@Composable
fun SongsScreen(viewModel: SongsViewModel = hiltViewModel()) {
    val songs by viewModel.songs.collectAsState()

    Scaffold { padding ->
        if (songs.isEmpty()) {
            Text(
                text = "No songs yet — add a folder and scan.",
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(songs, key = { it.id }) { song ->
                    ListItem(
                        headlineContent = { Text(song.title ?: song.fileName) },
                        supportingContent = { Text(song.artist ?: "Unknown artist") },
                        modifier = Modifier.clickable { viewModel.play(song.id) },
                    )
                }
            }
        }
    }
}
