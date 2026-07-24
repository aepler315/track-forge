package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.VariantMode
import java.util.Locale
import kotlin.math.max

import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.rememberCoroutineScope
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import kotlinx.coroutines.launch

import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import dev.trackforge.player.core.model.StemRegistryEntry

/** Now Playing screen overhaul (§18.4): art, variant pill, transport, and practice suite. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(viewModel: NowPlayingViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val song = uiState.currentSong
    val sheetState = rememberModalBottomSheetState()
    var showMixer by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text("Now Playing", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = song?.album ?: "Unknown Album",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { /* TODO: Minimize */ }) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Minimize")
                    }
                },
                actions = {
                    IconButton(onClick = { /* TODO: Overflow */ }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More options")
                    }
                }
            )
        }
    ) { padding ->
        if (song == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    text = "Nothing playing — tap a song in Songs or Queue to start.",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(32.dp)
                )
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Art Zone (§18.4)
            Spacer(modifier = Modifier.height(16.dp))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.size(120.dp),
                        tint = MaterialTheme.colorScheme.primaryContainer
                    )
                    // TODO: Coil Image for artSource
                }
            }

            // Variant Pill (§10 / §18.4)
            Spacer(modifier = Modifier.height(24.dp))
            VariantPill(
                currentMode = uiState.variantMode,
                hasInstrumental = uiState.hasInstrumental,
                hasStems = uiState.hasStems,
                onModeSelected = { mode ->
                    viewModel.setVariantMode(mode)
                    if (mode == VariantMode.STEMS) showMixer = true
                }
            )

            if (showMixer) {
                StemMixerSheet(
                    uiState = uiState,
                    onDismiss = { showMixer = false },
                    onUpdateRule = viewModel::updateStemMix,
                    onSave = { viewModel.saveStemMix(song.id) }
                )
            }

            // Song Info
            Spacer(modifier = Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title ?: song.fileName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist ?: "Unknown Artist",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { /* TODO: Favorite */ }) {
                    Icon(
                        if (song.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (song.favorite) Color.Red else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Seekbar
            Spacer(modifier = Modifier.height(16.dp))
            TransportSection(
                isPlaying = uiState.isPlaying,
                positionMs = uiState.positionMs,
                durationMs = uiState.durationMs,
                onSeek = viewModel::seekTo,
                onPrevious = viewModel::skipToPrevious,
                onToggle = viewModel::togglePlayPause,
                onNext = viewModel::skipToNext,
            )

            // Practice Tools (Expanding or bottom section)
            Spacer(modifier = Modifier.weight(1f))
            PracticeToolsSection(uiState, song, viewModel)
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
fun VariantPill(
    currentMode: VariantMode,
    hasInstrumental: Boolean,
    hasStems: Boolean,
    onModeSelected: (VariantMode) -> Unit
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        VariantMode.entries.forEachIndexed { index, mode ->
            val enabled = when (mode) {
                VariantMode.MAIN -> true
                VariantMode.INST -> hasInstrumental
                VariantMode.STEMS -> hasStems
            }
            SegmentedButton(
                selected = currentMode == mode,
                onClick = { onModeSelected(mode) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = VariantMode.entries.size),
                enabled = enabled,
                label = {
                    Text(
                        text = when (mode) {
                            VariantMode.MAIN -> "Main"
                            VariantMode.INST -> "Inst"
                            VariantMode.STEMS -> "Stems"
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StemMixerSheet(
    uiState: NowPlayingUiState,
    onDismiss: () -> Unit,
    onUpdateRule: (String, StemMixRule) -> Unit,
    onSave: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp, start = 16.dp, end = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Stem Mixer", style = MaterialTheme.typography.titleLarge)
                Row {
                    IconButton(onClick = { 
                        uiState.stems.forEach { stem ->
                            onUpdateRule(stem.canonicalName ?: stem.rawName, StemMixRule())
                        }
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset Flat")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onSave) {
                        Text("Save Mix")
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            
            if (uiState.stems.isEmpty()) {
                Text(
                    "No stems detected for this song.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(uiState.stems) { stem ->
                        val canonical = stem.canonicalName ?: stem.rawName
                        val rule = uiState.currentMix[canonical] ?: StemMixRule()
                        val registryEntry = uiState.stemRegistry.firstOrNull { it.canonicalName == stem.canonicalName }
                        
                        StemRow(
                            stem = stem,
                            rule = rule,
                            registryEntry = registryEntry,
                            onUpdate = { onUpdateRule(canonical, it) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StemRow(
    stem: Stem,
    rule: StemMixRule,
    registryEntry: StemRegistryEntry?,
    onUpdate: (StemMixRule) -> Unit
) {
    val color = registryEntry?.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
    
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(color.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote, // TODO: Use iconKey from registry
                    contentDescription = null,
                    tint = color
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = stem.canonicalName ?: stem.rawName,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { onUpdate(rule.copy(mute = !rule.mute)) }) {
                Icon(
                    if (rule.mute) Icons.Default.Close else Icons.Default.Mic, // Placeholder icons
                    contentDescription = "Mute",
                    tint = if (rule.mute) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }
        }
        Slider(
            value = rule.gainDb,
            onValueChange = { onUpdate(rule.copy(gainDb = it)) },
            valueRange = -24f..6f,
            modifier = Modifier.padding(start = 56.dp)
        )
    }
}

@Composable
private fun PracticeToolsSection(
    uiState: NowPlayingUiState,
    song: dev.trackforge.player.core.model.Song,
    viewModel: NowPlayingViewModel
) {
    var showPractice by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = { showPractice = !showPractice },
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Text(if (showPractice) "Hide Practice Tools" else "Show Practice Tools")
        }

        if (showPractice) {
            LazyColumn(modifier = Modifier.height(300.dp)) {
                item { SectionHeader("Speed (pitch-locked)") }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
            }
        }
    }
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
    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = positionMs.coerceIn(0L, duration).toFloat(),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..duration.toFloat(),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatMs(positionMs), style = MaterialTheme.typography.labelSmall)
            Text(formatMs(durationMs), style = MaterialTheme.typography.labelSmall)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(32.dp))
            }
            IconButton(
                onClick = onToggle,
                modifier = Modifier
                    .size(64.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(32.dp))
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(32.dp))
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    ListItem(headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) })
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val m = totalSec / 60
    val s = totalSec % 60
    return String.format(Locale.US, "%d:%02d", m, s)
}
