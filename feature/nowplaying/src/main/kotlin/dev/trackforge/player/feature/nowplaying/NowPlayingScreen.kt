package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.model.PracticeLoop
import java.util.Locale
import kotlin.math.max

/** Now Playing shell: transport (§18.4) + practice tools for the current song (§11). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(viewModel: NowPlayingViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val song = uiState.currentSong

    Scaffold(topBar = { TopAppBar(title = { Text("Now Playing") }) }) { padding ->
        if (song == null) {
            Text(
                text = "Nothing playing — tap a song in Songs or Queue to start.",
                modifier = Modifier.padding(padding).padding(16.dp),
            )
            return@Scaffold
        }

        var newLoopName by remember(song.id) { mutableStateOf("") }
        var newLoopStartSec by remember(song.id) { mutableStateOf("") }
        var newLoopEndSec by remember(song.id) { mutableStateOf("") }
        var newMarkerLabel by remember(song.id) { mutableStateOf("") }

        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                ListItem(
                    headlineContent = { Text(song.title ?: song.fileName) },
                    supportingContent = { Text(song.artist ?: "Unknown artist") },
                )
            }

            item {
                TransportSection(
                    isPlaying = uiState.isPlaying,
                    positionMs = uiState.positionMs,
                    durationMs = uiState.durationMs,
                    onSeek = viewModel::seekTo,
                    onPrevious = viewModel::skipToPrevious,
                    onToggle = viewModel::togglePlayPause,
                    onNext = viewModel::skipToNext,
                )
            }

            item { SectionHeader("A-B loops") }
            items(uiState.loops, key = { it.id }) { loop ->
                LoopRow(
                    loop = loop,
                    isActive = loop.id == uiState.practiceState?.activeLoopId,
                    onToggleActive = {
                        viewModel.toggleActiveLoop(song.id, loop.id, loop.id == uiState.practiceState?.activeLoopId)
                    },
                    onRemove = { viewModel.removeLoop(song.id, loop.id) },
                )
            }
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newLoopName,
                            onValueChange = { newLoopName = it },
                            label = { Text("Name") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = newLoopStartSec,
                            onValueChange = { newLoopStartSec = it },
                            label = { Text("Start (s)") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(100.dp),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = newLoopEndSec,
                            onValueChange = { newLoopEndSec = it },
                            label = { Text("End (s)") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(100.dp),
                            singleLine = true,
                        )
                    }
                    Button(
                        onClick = {
                            val startMs = (newLoopStartSec.toDoubleOrNull() ?: return@Button) * 1000
                            val endMs = (newLoopEndSec.toDoubleOrNull() ?: return@Button) * 1000
                            if (endMs <= startMs) return@Button
                            val name = newLoopName.ifBlank { "Loop ${uiState.loops.size + 1}" }
                            viewModel.addLoop(song.id, name, startMs.toLong(), endMs.toLong())
                            newLoopName = ""
                            newLoopStartSec = ""
                            newLoopEndSec = ""
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text("Add loop")
                    }
                }
            }

            item { SectionHeader("Cue markers") }
            items(uiState.markers, key = { it.id }) { marker ->
                ListItem(
                    headlineContent = { Text(marker.label) },
                    supportingContent = { Text("${marker.positionMs / 1000}s") },
                    trailingContent = {
                        IconButton(onClick = { viewModel.removeMarker(song.id, marker.id) }) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove marker")
                        }
                    },
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newMarkerLabel,
                        onValueChange = { newMarkerLabel = it },
                        label = { Text("Label") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Button(onClick = {
                        val label = newMarkerLabel.ifBlank { "Marker ${uiState.markers.size + 1}" }
                        viewModel.addMarkerAtCurrentPosition(song.id, label, uiState.positionMs)
                        newMarkerLabel = ""
                    }) {
                        Text("Add at current position")
                    }
                }
            }

            item { SectionHeader("Speed (pitch-locked)") }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(50, 75, 90, 100, 110, 125, 150).forEach { speed ->
                        FilterChip(
                            selected = (uiState.practiceState?.speedPct ?: 100) == speed,
                            onClick = { viewModel.setSpeed(song.id, speed) },
                            label = { Text("${speed}%") },
                        )
                    }
                }
            }
            item { SectionHeader("Pitch") }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(-5, -2, -1, 0, 1, 2, 5).forEach { semi ->
                        FilterChip(
                            selected = (uiState.practiceState?.pitchSemitones ?: 0) == semi,
                            onClick = { viewModel.setPitch(song.id, semi) },
                            label = {
                                Text(
                                    if (semi > 0) "+$semi"
                                    else if (semi == 0) "0"
                                    else "$semi",
                                )
                            },
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Formant preserve", style = MaterialTheme.typography.bodyLarge)
                    FilterChip(
                        selected = uiState.practiceState?.formantPreserve != false,
                        onClick = {
                            val cur = uiState.practiceState?.formantPreserve != false
                            viewModel.setFormantPreserve(song.id, !cur)
                        },
                        label = {
                            Text(
                                if (uiState.practiceState?.formantPreserve != false) "On" else "Off",
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportSection(
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val duration = max(durationMs, 1L)
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Slider(
            value = positionMs.coerceIn(0L, duration).toFloat(),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..duration.toFloat(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatMs(positionMs), style = MaterialTheme.typography.bodySmall)
            Text(formatMs(durationMs), style = MaterialTheme.typography.bodySmall)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous")
            }
            IconButton(onClick = onToggle) {
                if (isPlaying) {
                    Icon(Icons.Filled.Pause, contentDescription = "Pause")
                } else {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play")
                }
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next")
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    ListItem(headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) })
}

@Composable
private fun LoopRow(loop: PracticeLoop, isActive: Boolean, onToggleActive: () -> Unit, onRemove: () -> Unit) {
    ListItem(
        headlineContent = { Text(loop.name) },
        supportingContent = { Text("${loop.startMs / 1000}s – ${loop.endMs / 1000}s") },
        trailingContent = {
            Row {
                FilterChip(selected = isActive, onClick = onToggleActive, label = { Text(if (isActive) "Active" else "Activate") })
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove loop")
                }
            }
        },
    )
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val m = totalSec / 60
    val s = totalSec % 60
    return String.format(Locale.US, "%d:%02d", m, s)
}
