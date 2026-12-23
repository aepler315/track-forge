package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.common.LrcParser
import dev.trackforge.player.core.common.LoopEdit
import dev.trackforge.player.core.common.LoopPlay
import dev.trackforge.player.core.common.MiniPlayer
import dev.trackforge.player.core.common.SleepTimer
import dev.trackforge.player.core.common.SongRating
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.model.LyricsSource
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.VariantMode
import java.util.Locale
import kotlin.math.max

/** Now Playing screen overhaul (§18.4): art, variant pill, transport, and practice suite. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    onOpenContext: (String) -> Unit = {},
    onMinimize: () -> Unit = {},
    viewModel: NowPlayingViewModel = hiltViewModel(),
    openPractice: Boolean = false,
    /** R18.4-07 secondary row: queue and EQ open their own routes. */
    onOpenQueue: () -> Unit = {},
    onOpenEq: () -> Unit = {},
    /**
     * False in the expanded layout's persistent Now Playing pane (§18.0a [R18.0a-02]), which has
     * no browse context to minimize to.
     */
    showMinimize: Boolean = true,
) {
    val uiState by viewModel.uiState.collectAsState()
    val upNext by viewModel.upNext.collectAsState()
    var showQueuePeek by remember { mutableStateOf(false) }
    var showQuickMenu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val sleepRunning by viewModel.sleepRunning.collectAsState()
    val sleepRemainingMs by viewModel.sleepRemainingMs.collectAsState()
    val song = uiState.currentSong
    // §18.0a [R18.0a-04]: the open mixer survives rotation, fold/unfold and resize.
    var showMixer by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showPractice by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(openPractice) }
    var showLyrics by remember { mutableStateOf(false) }
    var overflowOpen by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenContext(uiState.contextTab) },
                    ) {
                        Text("Now Playing", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = uiState.playingFrom,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    if (showMinimize) {
                        IconButton(onClick = onMinimize) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Minimize")
                        }
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { overflowOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Incognito session") },
                                trailingIcon = {
                                    Switch(
                                        checked = uiState.incognito,
                                        onCheckedChange = { viewModel.setIncognito(it) },
                                    )
                                },
                                onClick = { viewModel.setIncognito(!uiState.incognito) },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (song == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    text = uiState.playbackError ?: "Nothing playing — tap a song in Songs or Queue to start.",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(32.dp),
                )
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            uiState.playbackError?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
            }
            // Art Zone (§18.4)
            Spacer(modifier = Modifier.height(16.dp))
            val gestures = uiState.chrome.artGestures(lyricsShown = showLyrics)
            val swipeThresholdPx = with(LocalDensity.current) { ART_SWIPE_THRESHOLD.toPx() }
            val openQuickMenu = {
                // R18.9-08: haptics on long-press menus, gated by the Haptics setting.
                if (uiState.chrome.haptics) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                showQuickMenu = true
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    // R18.4-02 art swipe prev/next, R18.4-10 swipe-up queue peek (BN-265). With both
                    // off no drag detector is installed, so the column scrolls; with swipe alone only
                    // horizontal drags are taken.
                    .then(
                        if (!gestures.swipe && !gestures.queuePeek) {
                            Modifier
                        } else {
                            Modifier.pointerInput(gestures, swipeThresholdPx) {
                                var dx = 0f
                                var dy = 0f
                                val onEnd = {
                                    when (NowPlayingChrome.classifyDrag(dx, dy, swipeThresholdPx, gestures)) {
                                        ArtDrag.NEXT -> viewModel.skipToNext()
                                        ArtDrag.PREVIOUS -> viewModel.skipToPrevious()
                                        ArtDrag.QUEUE_PEEK -> showQueuePeek = true
                                        ArtDrag.NONE -> Unit
                                    }
                                }
                                if (gestures.queuePeek) {
                                    detectDragGestures(onDragStart = { dx = 0f; dy = 0f }, onDragEnd = onEnd) { change, amount ->
                                        change.consume()
                                        dx += amount.x
                                        dy += amount.y
                                    }
                                } else {
                                    detectHorizontalDragGestures(onDragStart = { dx = 0f; dy = 0f }, onDragEnd = onEnd) { change, amount ->
                                        change.consume()
                                        dx += amount
                                    }
                                }
                            }
                        },
                    )
                    // R18.4-02 double-tap action and long-press quick menu.
                    .pointerInput(gestures) {
                        detectTapGestures(
                            onDoubleTap = when (gestures.doubleTap) {
                                DoubleTapAction.FAVORITE -> { _ -> viewModel.toggleFavorite() }
                                DoubleTapAction.PLAY_PAUSE -> { _ -> viewModel.togglePlayPause(fromPracticeTransport = false) }
                                DoubleTapAction.NONE -> null
                            },
                            onLongPress = if (gestures.longPressMenu) ({ _ -> openQuickMenu() }) else null,
                        )
                    }
                    // R18.9-01: every art gesture is also a TalkBack custom action.
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Previous track") { viewModel.skipToPrevious(); true },
                            CustomAccessibilityAction("Next track") { viewModel.skipToNext(); true },
                            CustomAccessibilityAction("Favorite") { viewModel.toggleFavorite(); true },
                            CustomAccessibilityAction("Quick menu") { showQuickMenu = true; true },
                            CustomAccessibilityAction("Queue peek") { showQueuePeek = true; true },
                        )
                    },
                shape = RoundedCornerShape(12.dp),
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (showLyrics) {
                        LyricsOverlay(
                            uiState = uiState,
                            onSeekLine = viewModel::seekToLyricLine,
                            onFetch = viewModel::fetchLyrics,
                            onNudgeOffset = viewModel::nudgeLyricsOffset,
                        )
                    } else if (ArtSource.coilModel(song.artSource) != null) {
                        AsyncImage(
                            model = ArtSource.coilModel(song.artSource),
                            contentDescription = "Album Art",
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            modifier = Modifier.size(120.dp),
                            tint = MaterialTheme.colorScheme.primaryContainer,
                        )
                    }
                    DropdownMenu(expanded = showQuickMenu, onDismissRequest = { showQuickMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (song.favorite) "Remove from favorites" else "Add to favorites") },
                            onClick = { showQuickMenu = false; viewModel.toggleFavorite() },
                        )
                        DropdownMenuItem(
                            text = { Text("Up next") },
                            onClick = { showQuickMenu = false; showQueuePeek = true },
                        )
                        DropdownMenuItem(
                            text = { Text(if (showPractice) "Hide practice tools" else "Show practice tools") },
                            onClick = { showQuickMenu = false; showPractice = !showPractice },
                        )
                        DropdownMenuItem(
                            text = { Text("Open queue") },
                            onClick = { showQuickMenu = false; onOpenQueue() },
                        )
                    }
                    if (uiState.lyricsButton) {
                        TextButton(
                            onClick = { showLyrics = !showLyrics },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp),
                        ) {
                            Text(if (showLyrics) "Art" else "Lyrics")
                        }
                    }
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
                },
            )
            val badge = MiniPlayer.badge(uiState.variantMode.name, uiState.stemsAltered)
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (uiState.variantMode == VariantMode.STEMS && uiState.hasStems) {
                AssistChip(
                    onClick = { showMixer = true },
                    label = { Text("Mixer") },
                    leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            if (showMixer) {
                StemMixerSheet(
                    uiState = uiState,
                    onDismiss = { showMixer = false },
                    onUpdateRule = viewModel::updateStemMix,
                    onMasterChange = viewModel::setMasterDb,
                    onReset = viewModel::resetStemMix,
                    onSave = { viewModel.saveStemMix(song.id) },
                    onSelectProfile = viewModel::setActiveStemProfile,
                )
            }

            // Song Info
            Spacer(modifier = Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title ?: song.fileName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = song.artist ?: "Unknown Artist",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (uiState.showFavorite) {
                    IconButton(onClick = viewModel::toggleFavorite) {
                        Icon(
                            if (song.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (song.favorite) Color.Red else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            if (uiState.showRating) {
                RatingRow(rating = song.rating, onStar = viewModel::cycleRating)
            }

            // Seekbar
            Spacer(modifier = Modifier.height(16.dp))
            TransportSection(
                isPlaying = uiState.isPlaying,
                positionMs = uiState.positionMs,
                durationMs = uiState.durationMs,
                shuffleMode = uiState.shuffleMode,
                repeatMode = uiState.repeatMode,
                onSeek = viewModel::seekTo,
                onPrevious = viewModel::skipToPrevious,
                // R11-20: Play counts in only while the Practice tools are open (BN-211).
                onToggle = { viewModel.togglePlayPause(fromPracticeTransport = showPractice) },
                onNext = viewModel::skipToNext,
                onJumpBack = viewModel::jumpBack,
                onToggleShuffle = viewModel::toggleShuffle,
                onShuffleMode = viewModel::setShuffleMode,
                onCycleRepeat = viewModel::cycleRepeat,
                waveform = uiState.waveform,
                showWaveform = showPractice || uiState.waveform.useWaveform,
                loops = uiState.loops,
                activeLoopId = uiState.practiceState?.activeLoopId,
                markers = uiState.markers,
                pendingLoopA = uiState.pendingLoopA,
                pendingLoopB = uiState.pendingLoopB,
                onMoveHandle = viewModel::moveLoopHandle,
            )

            SleepTimerRow(
                running = sleepRunning,
                remainingMs = sleepRemainingMs,
                onToggle = viewModel::toggleSleepTimer,
                onStartMinutes = viewModel::startSleepTimer,
                onCancel = viewModel::cancelSleepTimer,
            )

            if (uiState.chrome.secondaryRow) {
                SecondaryRow(
                    practiceOn = showPractice,
                    sleepRunning = sleepRunning,
                    onJumpBack = viewModel::jumpBack,
                    onTogglePractice = { showPractice = !showPractice },
                    onToggleSleep = viewModel::toggleSleepTimer,
                    onOpenEq = onOpenEq,
                    onOpenQueue = onOpenQueue,
                )
            }

            if (showQueuePeek) {
                QueuePeekSheet(
                    upNext = upNext,
                    onDismiss = { showQueuePeek = false },
                    onOpenQueue = {
                        showQueuePeek = false
                        onOpenQueue()
                    },
                )
            }

            if (uiState.techReadout.isNotEmpty()) {
                Text(
                    text = uiState.techReadout,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            // Practice Tools (Expanding or bottom section)
            Spacer(modifier = Modifier.height(16.dp))
            PracticeToolsSection(uiState, song, viewModel, showPractice) { showPractice = it }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/** R18.4-07 secondary row (toggleable, `ui.npSecondaryRow`): jump-back · practice · sleep timer · EQ · queue. */
@Composable
private fun SecondaryRow(
    practiceOn: Boolean,
    sleepRunning: Boolean,
    onJumpBack: () -> Unit,
    onTogglePractice: () -> Unit,
    onToggleSleep: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(onClick = onJumpBack) { Icon(Icons.Default.Replay, contentDescription = "Jump back") }
        IconButton(onClick = onTogglePractice) {
            Icon(
                Icons.Default.Mic,
                contentDescription = if (practiceOn) "Hide practice tools" else "Practice",
                tint = if (practiceOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = onToggleSleep) {
            Icon(
                Icons.Default.Bedtime,
                contentDescription = "Sleep timer",
                tint = if (sleepRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = onOpenEq) { Icon(Icons.Default.Tune, contentDescription = "Equalizer") }
        IconButton(onClick = onOpenQueue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue") }
    }
}

/** R18.4-10 queue peek (`ui.npQueuePeek`): the next rows, with a way into the full queue. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueuePeekSheet(upNext: List<dev.trackforge.player.core.model.Song>, onDismiss: () -> Unit, onOpenQueue: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Up next", style = MaterialTheme.typography.titleMedium)
            if (upNext.isEmpty()) {
                Text(
                    "Nothing queued after this track.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            upNext.forEach { next ->
                ListItem(
                    headlineContent = { Text(next.title ?: next.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(next.artist ?: "Unknown Artist", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
            TextButton(onClick = onOpenQueue, modifier = Modifier.align(Alignment.End)) { Text("Open queue") }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private val ART_SWIPE_THRESHOLD = 56.dp

@Composable
private fun RatingRow(rating: Int, onStar: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (star in 1..SongRating.STARS) {
            val fill = SongRating.fill(star, rating)
            IconButton(onClick = { onStar(star) }) {
                Icon(
                    imageVector = when (fill) {
                        SongRating.Fill.FULL -> Icons.Filled.Star
                        SongRating.Fill.HALF -> Icons.AutoMirrored.Filled.StarHalf
                        SongRating.Fill.EMPTY -> Icons.Filled.StarBorder
                    },
                    contentDescription = "Rate $star",
                    tint = if (fill == SongRating.Fill.EMPTY) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

@Composable
fun VariantPill(
    currentMode: VariantMode,
    hasInstrumental: Boolean,
    hasStems: Boolean,
    onModeSelected: (VariantMode) -> Unit,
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
                    val fellBack = currentMode == mode && !enabled && mode != VariantMode.MAIN
                    Text(
                        text = when (mode) {
                            VariantMode.MAIN -> "Main"
                            VariantMode.INST -> if (fellBack) "Inst ○" else "Inst"
                            VariantMode.STEMS -> if (fellBack) "Stems ○" else "Stems"
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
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
    onMasterChange: (Float) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    onSelectProfile: (Long?) -> Unit,
) {
    // §18.0a [R18.0a-03]: a side sheet on medium/expanded widths, the bottom sheet on compact.
    val presentation = MixerPresentation.forWidthDp(LocalConfiguration.current.screenWidthDp.toFloat())
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp, start = 16.dp, end = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Stem Mixer", style = MaterialTheme.typography.titleLarge)
                Row {
                    IconButton(onClick = onReset) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset Flat")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onSave) {
                        Text("Save Mix")
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            ProfileDropdown(
                profiles = uiState.stemProfiles,
                activeProfileId = uiState.activeProfileId,
                onSelect = onSelectProfile,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text("Master", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = uiState.masterDb,
                onValueChange = onMasterChange,
                valueRange = -24f..6f,
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (uiState.stems.isEmpty()) {
                Text(
                    "No stems detected for this song.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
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
                            onUpdate = { onUpdateRule(canonical, it) },
                        )
                    }
                }
            }
        }
    }
    when (presentation) {
        MixerPresentation.SIDE_SHEET -> MixerSideSheet(onDismiss = onDismiss, content = content)
        MixerPresentation.BOTTOM_SHEET -> ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(),
        ) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileDropdown(
    profiles: List<StemProfile>,
    activeProfileId: Long?,
    onSelect: (Long?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = profiles.firstOrNull { it.id == activeProfileId }?.name ?: "None"
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Profile") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("None") },
                onClick = {
                    onSelect(null)
                    expanded = false
                },
            )
            profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile.name) },
                    onClick = {
                        onSelect(profile.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun StemRow(
    stem: Stem,
    rule: StemMixRule,
    registryEntry: StemRegistryEntry?,
    onUpdate: (StemMixRule) -> Unit,
) {
    val color = registryEntry?.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.primary

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(color.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote, // TODO: Use iconKey from registry
                    contentDescription = null,
                    tint = color,
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = stem.canonicalName ?: stem.rawName,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onUpdate(rule.copy(mute = !rule.mute)) }) {
                Icon(
                    if (rule.mute) Icons.Default.Close else Icons.Default.Mic,
                    contentDescription = "Mute",
                    tint = if (rule.mute) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            FilterChip(
                selected = rule.solo,
                onClick = { onUpdate(rule.copy(solo = !rule.solo)) },
                label = { Text("S") },
            )
        }
        Slider(
            value = rule.gainDb,
            onValueChange = { onUpdate(rule.copy(gainDb = it)) },
            valueRange = -24f..6f,
            modifier = Modifier.padding(start = 56.dp),
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PracticeToolsSection(
    uiState: NowPlayingUiState,
    song: dev.trackforge.player.core.model.Song,
    viewModel: NowPlayingViewModel,
    showPractice: Boolean,
    onShowPractice: (Boolean) -> Unit,
) {

    Column(modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = { onShowPractice(!showPractice) },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(if (showPractice) "Hide Practice Tools" else "Show Practice Tools")
        }

        if (showPractice) {
            LazyColumn(modifier = Modifier.height(300.dp).testTag("practice-tools")) {
                item { SectionHeader("Metronome") }
                item {
                    MetronomePanel(uiState = uiState, songId = song.id, viewModel = viewModel)
                }

                item { SectionHeader("Speed trainer") }
                item {
                    SpeedTrainerPanel(uiState = uiState, viewModel = viewModel)
                }

                item { SectionHeader("Speed (pitch-locked)") }
                item {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(50, 75, 90, 100, 110, 125, 150).forEach { speed ->
                            FilterChip(
                                selected = (uiState.practiceState?.speedPct ?: 100) == speed,
                                onClick = { viewModel.setSpeed(song.id, speed) },
                                label = { Text("$speed%") },
                            )
                        }
                    }
                }
                item { SectionHeader("Pitch") }
                item {
                    FlowRow(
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

                item { SectionHeader("A-B loops") }
                item {
                    LoopEditRail(uiState = uiState, viewModel = viewModel)
                }
                items(uiState.loops, key = { it.id }) { loop ->
                    LoopRow(
                        loop = loop,
                        isActive = loop.id == uiState.practiceState?.activeLoopId,
                        onToggleActive = {
                            viewModel.toggleActiveLoop(song.id, loop.id, loop.id == uiState.practiceState?.activeLoopId)
                        },
                        onRemove = { viewModel.removeLoop(song.id, loop.id) },
                        onPlayCount = { viewModel.setLoopPlayCount(loop.id, it) },
                        onColor = { viewModel.setLoopColor(loop.id, it) },
                        onRename = { viewModel.renameLoop(loop.id, it) },
                    )
                }

                item { SectionHeader("Isolation / trim / notes") }
                item {
                    IsolationTrimNotes(uiState = uiState, songId = song.id, viewModel = viewModel)
                }

                item { SectionHeader("Cue markers") }
                item {
                    Button(
                        onClick = viewModel::addMarkerHere,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) {
                        Text("Add marker")
                    }
                }
                items(uiState.markers, key = { it.id }) { marker ->
                    Column {
                        ListItem(
                            headlineContent = {
                                RenameField(
                                    value = marker.label,
                                    onCommit = { viewModel.renameMarker(marker.id, it) },
                                )
                            },
                            supportingContent = { Text("${marker.positionMs / 1000}s") },
                            leadingContent = { ColorDot(marker.colorArgb) },
                            trailingContent = {
                                Row {
                                    TextButton(onClick = { viewModel.seekTo(marker.positionMs) }) {
                                        Text("Jump")
                                    }
                                    IconButton(onClick = { viewModel.removeMarker(song.id, marker.id) }) {
                                        Icon(Icons.Filled.Close, contentDescription = "Remove marker")
                                    }
                                }
                            },
                        )
                        ColorSwatchRow(
                            selected = marker.colorArgb,
                            onSelect = { viewModel.setMarkerColor(marker.id, it) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetronomePanel(uiState: NowPlayingUiState, songId: Long, viewModel: NowPlayingViewModel) {
    val st = uiState.practiceState
    val bpm = st?.bpm?.takeIf { it > 1f } ?: 120f
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Click", modifier = Modifier.weight(1f))
            Switch(
                checked = st?.metronomeOn == true,
                onCheckedChange = { viewModel.setMetronomeOn(songId, it) },
            )
        }
        Text(
            text = String.format(Locale.US, "%.1f BPM  %d/%d", bpm, st?.timeSigNum ?: 4, st?.timeSigDen ?: 4),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        val tapHaptics = LocalHapticFeedback.current
        Button(
            onClick = {
                // R18.9-08: haptics on the tap-tempo pad, gated by the Haptics setting.
                if (uiState.chrome.haptics) tapHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.tapTempo()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Tap tempo")
        }
    }
}

@Composable
private fun IsolationTrimNotes(uiState: NowPlayingUiState, songId: Long, viewModel: NowPlayingViewModel) {
    val st = uiState.practiceState
    val iso = st?.channelIso ?: PracticeState.ISO_BOTH
    var notes by remember(st?.notes) { mutableStateOf(st?.notes.orEmpty()) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = iso == PracticeState.ISO_BOTH,
                onClick = { viewModel.setChannelIso(songId, PracticeState.ISO_BOTH) },
                label = { Text("LR") },
            )
            FilterChip(
                selected = iso == PracticeState.ISO_LEFT,
                onClick = { viewModel.setChannelIso(songId, PracticeState.ISO_LEFT) },
                label = { Text("L") },
            )
            FilterChip(
                selected = iso == PracticeState.ISO_RIGHT,
                onClick = { viewModel.setChannelIso(songId, PracticeState.ISO_RIGHT) },
                label = { Text("R") },
            )
        }
        Text("Trim ${String.format(Locale.US, "%+.1f dB", st?.trimDb ?: 0f)}", style = MaterialTheme.typography.labelMedium)
        Slider(
            value = st?.trimDb ?: 0f,
            onValueChange = { viewModel.setTrim(songId, it) },
            valueRange = -15f..15f,
        )
        OutlinedTextField(
            value = notes,
            onValueChange = {
                notes = it
                viewModel.setNotes(songId, it)
            },
            label = { Text("Notes") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        TextButton(onClick = viewModel::clearPractice, modifier = Modifier.fillMaxWidth()) {
            Text("Clear practice")
        }
    }
}

@Composable
private fun SpeedTrainerPanel(uiState: NowPlayingUiState, viewModel: NowPlayingViewModel) {
    val run = uiState.speedTrainer.run
    var draft by remember { mutableStateOf(uiState.speedTrainer.defaults) }
    LaunchedEffect(uiState.speedTrainer.defaults, run.running) {
        if (!run.running) draft = uiState.speedTrainer.defaults
    }
    val enabled = !run.running
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = when {
                run.completed && !run.running -> "Done at ${run.currentPct}%"
                run.running && run.completed -> "Holding ${run.currentPct}%"
                run.running -> "${run.currentPct}% · pass ${run.passesAtStep}/${run.config.passesPerStep}"
                else -> {
                    val step = if (draft.incrementPct >= 0) "+${draft.incrementPct}" else "${draft.incrementPct}"
                    "Start ${draft.startPct}% → ${draft.targetPct}%  ($step% / ${draft.passesPerStep} passes)"
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        TrainerSlider("Start", draft.startPct, 25f..200f, enabled) {
            draft = draft.copy(startPct = it)
        }
        TrainerSlider("Step", draft.incrementPct, -10f..10f, enabled) {
            draft = draft.copy(incrementPct = it.coerceIn(-10, 10).let { v -> if (v == 0) 1 else v })
        }
        TrainerSlider("Passes", draft.passesPerStep, 1f..8f, enabled) {
            draft = draft.copy(passesPerStep = it.coerceIn(1, 8))
        }
        TrainerSlider("Target", draft.targetPct, 25f..200f, enabled) {
            draft = draft.copy(targetPct = it)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = draft.onComplete == SpeedTrainer.OnComplete.CONTINUE,
                onClick = { if (enabled) draft = draft.copy(onComplete = SpeedTrainer.OnComplete.CONTINUE) },
                enabled = enabled,
                label = { Text("Continue") },
            )
            FilterChip(
                selected = draft.onComplete == SpeedTrainer.OnComplete.STOP,
                onClick = { if (enabled) draft = draft.copy(onComplete = SpeedTrainer.OnComplete.STOP) },
                enabled = enabled,
                label = { Text("Stop") },
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (run.running) viewModel.stopSpeedTrainer()
                    else viewModel.startSpeedTrainer(draft)
                },
            ) {
                Text(if (run.running) "Stop trainer" else "Start trainer")
            }
            TextButton(
                onClick = { viewModel.saveSpeedTrainerDefaults(draft) },
                enabled = enabled,
            ) {
                Text("Save defaults")
            }
        }
    }
}

@Composable
private fun TrainerSlider(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text("$label $value", style = MaterialTheme.typography.labelMedium)
        Slider(
            value = value.toFloat().coerceIn(range.start, range.endInclusive),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range,
            enabled = enabled,
        )
    }
}

@Composable
private fun LoopEditRail(uiState: NowPlayingUiState, viewModel: NowPlayingViewModel) {
    val canNudge = uiState.practiceState?.activeLoopId != null ||
        (uiState.pendingLoopA != null && uiState.pendingLoopB != null)
    val pendingLabel = buildString {
        uiState.pendingLoopA?.let { append("A ${formatLoopMs(it)}") }
        if (uiState.pendingLoopA != null && uiState.pendingLoopB != null) append("  ")
        uiState.pendingLoopB?.let { append("B ${formatLoopMs(it)}") }
    }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = viewModel::markLoopA) { Text("Set A") }
            Button(onClick = viewModel::markLoopB) { Text("Set B") }
            Button(onClick = viewModel::addLoopHere) { Text("Add loop") }
            val canSave = uiState.pendingLoopA != null && uiState.pendingLoopB != null
            TextButton(onClick = viewModel::savePendingLoop, enabled = canSave) {
                Text("Save loop")
            }
        }
        if (pendingLabel.isNotEmpty()) {
            Text(
                text = pendingLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AssistChip(
                onClick = { viewModel.nudgeLoop(LoopEdit.Handle.A, -1) },
                enabled = canNudge,
                label = { Text("A−") },
            )
            AssistChip(
                onClick = { viewModel.nudgeLoop(LoopEdit.Handle.A, 1) },
                enabled = canNudge,
                label = { Text("A+") },
            )
            AssistChip(
                onClick = { viewModel.nudgeLoop(LoopEdit.Handle.B, -1) },
                enabled = canNudge,
                label = { Text("B−") },
            )
            AssistChip(
                onClick = { viewModel.nudgeLoop(LoopEdit.Handle.B, 1) },
                enabled = canNudge,
                label = { Text("B+") },
            )
        }
    }
}

@Composable
private fun LoopRow(
    loop: PracticeLoop,
    isActive: Boolean,
    onToggleActive: () -> Unit,
    onRemove: () -> Unit,
    onPlayCount: (Int) -> Unit,
    onColor: (Int) -> Unit,
    onRename: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = {
                RenameField(value = loop.name, onCommit = onRename)
            },
            supportingContent = {
                Text("${formatLoopMs(loop.startMs)} – ${formatLoopMs(loop.endMs)}  ·  ${LoopPlay.label(loop.playCount)}")
            },
            leadingContent = { ColorDot(loop.colorArgb) },
            trailingContent = {
                Row {
                    FilterChip(selected = isActive, onClick = onToggleActive, label = { Text(if (isActive) "Active" else "Activate") })
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove loop")
                    }
                }
            },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoopPlay.COUNT_OPTIONS.forEach { count ->
                FilterChip(
                    selected = loop.playCount == count,
                    onClick = { onPlayCount(count) },
                    label = { Text(LoopPlay.label(count)) },
                )
            }
        }
        ColorSwatchRow(selected = loop.colorArgb, onSelect = onColor)
    }
}

@Composable
private fun ColorSwatchRow(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LoopPlay.COLORS.forEach { color ->
            val on = selected == color
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(color))
                    .then(
                        if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        else Modifier,
                    )
                    .clickable { onSelect(color) },
            )
        }
    }
}

@Composable
private fun RenameField(value: String, onCommit: (String) -> Unit) {
    var draft by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focus ->
                if (!focus.isFocused && draft != value) onCommit(draft)
            },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onCommit(draft) }),
        textStyle = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun ColorDot(colorArgb: Int) {
    Box(
        modifier = Modifier
            .size(16.dp)
            .clip(CircleShape)
            .background(Color(colorArgb)),
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun TransportSection(
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    shuffleMode: ShuffleMode = ShuffleMode.OFF,
    repeatMode: RepeatMode = RepeatMode.OFF,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onJumpBack: () -> Unit,
    onToggleShuffle: () -> Unit = {},
    onShuffleMode: (ShuffleMode) -> Unit = {},
    onCycleRepeat: () -> Unit = {},
    waveform: dev.trackforge.player.core.data.waveform.WaveformView,
    showWaveform: Boolean,
    loops: List<PracticeLoop>,
    activeLoopId: Long?,
    markers: List<dev.trackforge.player.core.model.PracticeMarker>,
    pendingLoopA: Long? = null,
    pendingLoopB: Long? = null,
    onMoveHandle: (LoopEdit.Handle, Long) -> Unit = { _, _ -> },
) {
    val duration = max(durationMs, 1L)
    Column(modifier = Modifier.fillMaxWidth()) {
        val peaks = waveform.peaks
        if (showWaveform && peaks != null && peaks.bins > 0) {
            WaveformBar(
                peaks = peaks,
                positionMs = positionMs,
                durationMs = duration,
                loops = loops,
                activeLoopId = activeLoopId,
                markers = markers,
                lrSplit = waveform.lrSplit && peaks.channelCount > 1,
                fineScrub = waveform.fineScrub,
                onSeek = onSeek,
                pendingLoopA = pendingLoopA,
                pendingLoopB = pendingLoopB,
                onMoveHandle = onMoveHandle,
            )
        } else {
            SeekSlider(positionMs = positionMs, durationMs = duration, onSeek = onSeek)
        }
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
            var shuffleMenu by remember { mutableStateOf(false) }
            val shuffleOn = shuffleMode != ShuffleMode.OFF
            Box {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .combinedClickable(onClick = onToggleShuffle, onLongClick = { shuffleMenu = true }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Shuffle,
                        contentDescription = "Shuffle",
                        modifier = Modifier.size(28.dp),
                        tint = if (shuffleOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                DropdownMenu(expanded = shuffleMenu, onDismissRequest = { shuffleMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Songs") },
                        onClick = { onShuffleMode(ShuffleMode.SONGS); shuffleMenu = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Album blocks") },
                        onClick = { onShuffleMode(ShuffleMode.ALBUM_BLOCKS); shuffleMenu = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Artist blocks") },
                        onClick = { onShuffleMode(ShuffleMode.ARTIST_BLOCKS); shuffleMenu = false },
                    )
                    DropdownMenuItem(
                        text = { Text("Within context") },
                        onClick = { onShuffleMode(ShuffleMode.WITHIN_CONTEXT); shuffleMenu = false },
                    )
                }
            }
            IconButton(onClick = onJumpBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Replay, contentDescription = "Jump back", modifier = Modifier.size(28.dp))
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(32.dp))
            }
            IconButton(
                onClick = onToggle,
                modifier = Modifier
                    .size(64.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(32.dp)),
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(32.dp))
            }
            IconButton(onClick = onCycleRepeat, modifier = Modifier.size(48.dp)) {
                val repeatOn = repeatMode != RepeatMode.OFF
                Icon(
                    if (repeatMode == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    contentDescription = "Repeat",
                    modifier = Modifier.size(28.dp),
                    tint = if (repeatOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SleepTimerRow(
    running: Boolean,
    remainingMs: Long,
    onToggle: () -> Unit,
    onStartMinutes: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val label = when {
        !running -> "Sleep"
        remainingMs > 0L -> SleepTimer.formatRemaining(remainingMs)
        else -> "end"
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Row(
                modifier = Modifier.combinedClickable(
                    onClick = onToggle,
                    onLongClick = { menuOpen = true },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Bedtime,
                    contentDescription = "Sleep timer",
                    tint = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                SleepTimer.PRESETS_MIN.forEach { minutes ->
                    DropdownMenuItem(
                        text = { Text("$minutes min") },
                        onClick = {
                            onStartMinutes(minutes)
                            menuOpen = false
                        },
                    )
                }
                if (running) {
                    DropdownMenuItem(
                        text = { Text("Cancel") },
                        onClick = {
                            onCancel()
                            menuOpen = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsOverlay(
    uiState: NowPlayingUiState,
    onSeekLine: (Long) -> Unit,
    onFetch: () -> Unit,
    onNudgeOffset: (Long) -> Unit,
) {
    val view = uiState.lyrics
    val offsetMs = view.lyrics?.offsetMs ?: 0L
    val active = if (uiState.syncedHighlight) {
        LrcParser.activeIndex(view.lines, uiState.positionMs, offsetMs, view.synced)
    } else {
        -1
    }
    val listState = rememberLazyListState()
    LaunchedEffect(active) {
        if (active >= 0) {
            runCatching { listState.animateScrollToItem(active) }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(8.dp),
    ) {
        Text(
            text = when (view.lyrics?.source) {
                LyricsSource.EMBEDDED -> "Embedded"
                LyricsSource.LRC -> ".lrc"
                LyricsSource.ONLINE -> "Online"
                null -> "No lyrics"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(end = 72.dp),
        )
        if (view.lines.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No lyrics — Fetch from LRCLIB",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                itemsIndexed(view.lines) { index, line ->
                    val on = index == active
                    Text(
                        text = line.text,
                        fontSize = uiState.lyricsFontSp.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        color = if (on) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = uiState.tapLineToSeek && view.synced) {
                                onSeekLine(line.startMs)
                            }
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row {
                TextButton(onClick = { onNudgeOffset(-100) }, enabled = view.lyrics != null) {
                    Text("−100ms")
                }
                TextButton(onClick = { onNudgeOffset(100) }, enabled = view.lyrics != null) {
                    Text("+100ms")
                }
            }
            if (offsetMs != 0L) {
                Text(
                    text = "${offsetMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            TextButton(onClick = onFetch) { Text("Fetch") }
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

private fun formatLoopMs(ms: Long): String {
    val total = ms.coerceAtLeast(0)
    val m = total / 60_000
    val s = (total % 60_000) / 1000
    val frac = total % 1000
    return String.format(Locale.US, "%d:%02d.%03d", m, s, frac)
}
