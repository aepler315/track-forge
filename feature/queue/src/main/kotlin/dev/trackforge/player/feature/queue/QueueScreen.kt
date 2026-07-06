package dev.trackforge.player.feature.queue

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(viewModel: QueueViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Queue") },
                actions = {
                    if (uiState.entries.isNotEmpty()) {
                        IconButton(onClick = { viewModel.clear() }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear queue")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.entries.isEmpty()) {
            Text(
                text = "Queue is empty — tap a song to play it.",
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                items(uiState.entries, key = { it.queueItem.id }) { entry ->
                    val isCurrent = entry.queueItem.id == uiState.playbackState.currentQueueItemId
                    ListItem(
                        headlineContent = { Text(entry.song.title ?: entry.song.fileName) },
                        supportingContent = { Text(entry.song.artist ?: "Unknown artist") },
                        trailingContent = {
                            IconButton(onClick = { viewModel.remove(entry.queueItem.id) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove from queue")
                            }
                        },
                        colors = if (isCurrent) {
                            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        } else {
                            ListItemDefaults.colors()
                        },
                        modifier = Modifier.clickable { viewModel.playItem(entry.queueItem.id) },
                    )
                }
            }
        }
    }
}
