package dev.trackforge.player.feature.nowplaying

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import dev.trackforge.player.core.data.health.VariantCandidate
import dev.trackforge.player.core.data.health.VariantGap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.common.LrcParser
import dev.trackforge.player.core.common.LoopEdit
import dev.trackforge.player.core.common.LoopPlay
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.model.LyricsSource
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.VariantMode
import java.util.Locale
import kotlin.math.max

/** Now Playing (§18.4): the screen's state and sheets around [NowPlayingLayout]. */
@Composable
fun NowPlayingScreen(
    onOpenContext: (String) -> Unit = {},
    onMinimize: () -> Unit = {},
    viewModel: NowPlayingViewModel = hiltViewModel(),
    openPractice: Boolean = false,
    /** R18.4-07 secondary row: queue and EQ open their own routes. */
    onOpenQueue: () -> Unit = {},
    onOpenEq: () -> Unit = {},
    /** Opens the music folder list, from the "why is there no instrumental" dialog. */
    onManageFolders: (() -> Unit)? = null,
    /**
     * False in the expanded layout's persistent Now Playing pane (§18.0a [R18.0a-02]), which has
     * no browse context to minimize to.
     */
    showMinimize: Boolean = true,
) {
    val uiState by viewModel.uiState.collectAsState()
    val upNext by viewModel.upNext.collectAsState()
    val gap by viewModel.variantGap.collectAsState()
    val sleepRunning by viewModel.sleepRunning.collectAsState()
    val sleepRemainingMs by viewModel.sleepRemainingMs.collectAsState()
    var showQueuePeek by remember { mutableStateOf(false) }
    // §18.0a [R18.0a-04]: the open mixer survives rotation, fold/unfold and resize.
    var showMixer by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showPractice by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(openPractice) }
    var showLyrics by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val song = uiState.currentSong

    // §18.0b [R18.0b-04]: Back closes the practice tools and the lyrics before it leaves the screen.
    BackHandler(enabled = showMinimize && song != null && (showLyrics || (showPractice && !openPractice))) {
        if (showPractice && !openPractice) showPractice = false else showLyrics = false
    }

    NowPlayingLayout(
        uiState = uiState,
        actions = NowPlayingActions(
            onMinimize = onMinimize,
            onOpenContext = { onOpenContext(uiState.contextTab) },
            onIncognito = viewModel::setIncognito,
            onVariant = { mode ->
                viewModel.setVariantMode(mode)
                if (mode == VariantMode.STEMS) showMixer = true
            },
            onMissingVariant = viewModel::explainVariant,
            onMixer = { showMixer = true },
            onFavorite = viewModel::toggleFavorite,
            onStar = viewModel::cycleRating,
            onSeek = viewModel::seekTo,
            onPrevious = viewModel::skipToPrevious,
            // R11-20: Play counts in only while the Practice tools are open (BN-211).
            onToggle = { viewModel.togglePlayPause(fromPracticeTransport = showPractice) },
            onNext = viewModel::skipToNext,
            onToggleShuffle = viewModel::toggleShuffle,
            onShuffleMode = viewModel::setShuffleMode,
            onCycleRepeat = viewModel::cycleRepeat,
            onJumpBack = viewModel::jumpBack,
            onTogglePractice = { showPractice = !showPractice },
            onToggleSleep = viewModel::toggleSleepTimer,
            onSleepMinutes = viewModel::startSleepTimer,
            onCancelSleep = viewModel::cancelSleepTimer,
            onOpenEq = onOpenEq,
            onOpenQueue = onOpenQueue,
        ),
        showPractice = showPractice,
        sleep = SleepState(sleepRunning, sleepRemainingMs),
        showMinimize = showMinimize,
        art = { modifier ->
            if (song != null) {
                ArtZone(
                    uiState = uiState,
                    song = song,
                    viewModel = viewModel,
                    showLyrics = showLyrics,
                    onShowLyrics = { showLyrics = it },
                    onQueuePeek = { showQueuePeek = true },
                    onPractice = { showPractice = true },
                    onOpenQueue = onOpenQueue,
                    modifier = modifier,
                )
            }
        },
        practice = { modifier -> if (song != null) PracticeToolsSection(uiState, song, viewModel, modifier) },
        seekBar = {
            SeekBar(
                uiState = uiState,
                showWaveform = showPractice || uiState.waveform.useWaveform,
                onSeek = viewModel::seekTo,
                onMoveHandle = viewModel::moveLoopHandle,
            )
        },
    )

    if (song != null && showMixer) {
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
    if (song != null && showQueuePeek) {
        QueuePeekSheet(
            upNext = upNext,
            onDismiss = { showQueuePeek = false },
            onOpenQueue = {
                showQueuePeek = false
                onOpenQueue()
            },
        )
    }
    gap?.let {
        VariantGapDialog(
            gap = it,
            onAttach = viewModel::attachVariant,
            onRescan = viewModel::rescanForVariants,
            onManageFolders = onManageFolders,
            onDismiss = viewModel::dismissVariantGap,
        )
    }
}

/** The cover or the lyrics, with the R18.4-02 gestures and the long-press menu. */
@Composable
private fun ArtZone(
    uiState: NowPlayingUiState,
    song: dev.trackforge.player.core.model.Song,
    viewModel: NowPlayingViewModel,
    showLyrics: Boolean,
    onShowLyrics: (Boolean) -> Unit,
    onQueuePeek: () -> Unit,
    onPractice: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var showQuickMenu by remember { mutableStateOf(false) }
    val gestures = uiState.chrome.artGestures(lyricsShown = showLyrics)
    val swipeThresholdPx = with(LocalDensity.current) { ART_SWIPE_THRESHOLD.toPx() }
    val openQuickMenu = {
        // R18.9-08: haptics on long-press menus, gated by the Haptics setting.
        if (uiState.chrome.haptics) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        showQuickMenu = true
    }
    Card(
        modifier = modifier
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
                                ArtDrag.QUEUE_PEEK -> onQueuePeek()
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
                    CustomAccessibilityAction("Queue peek") { onQueuePeek(); true },
                )
            },
        shape = RoundedCornerShape(16.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (showLyrics) {
                LyricsOverlay(
                    uiState = uiState,
                    onSeekLine = viewModel::seekToLyricLine,
                    onFetch = viewModel::fetchLyrics,
                    onNudgeOffset = viewModel::nudgeLyricsOffset,
                )
            } else {
                Cover(song, Modifier.fillMaxSize())
            }
            DropdownMenu(expanded = showQuickMenu, onDismissRequest = { showQuickMenu = false }) {
                DropdownMenuItem(
                    text = { Text(if (song.favorite) "Remove from favorites" else "Add to favorites") },
                    onClick = { showQuickMenu = false; viewModel.toggleFavorite() },
                )
                DropdownMenuItem(
                    text = { Text("Up next") },
                    onClick = { showQuickMenu = false; onQueuePeek() },
                )
                DropdownMenuItem(
                    text = { Text("Show practice tools") },
                    onClick = { showQuickMenu = false; onPractice() },
                )
                DropdownMenuItem(
                    text = { Text("Open queue") },
                    onClick = { showQuickMenu = false; onOpenQueue() },
                )
            }
            if (uiState.lyricsButton) {
                // Its own background: the cover below can have any colour.
                FilledTonalButton(
                    onClick = { onShowLyrics(!showLyrics) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                ) {
                    Text(if (showLyrics) "Art" else "Lyrics")
                }
            }
        }
    }
}

/** Why this song has no instrumental or stems, and what can be done about it (BN-465). */
@Composable
internal fun VariantGapDialog(
    gap: VariantGap,
    onAttach: (VariantCandidate) -> Unit,
    onRescan: () -> Unit,
    onManageFolders: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val stems = gap.mode == VariantMode.STEMS
    val folder = if (stems) "Stems" else "Instrumentals"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (stems) "No stems for this song" else "No instrumental for this song") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    when (gap.reason) {
                        VariantGap.Reason.NO_FOLDER -> "No $folder folder has been added to the library yet."
                        VariantGap.Reason.SCANNING ->
                            "The library is still being scanned. $folder are matched while the scan runs, so try again in a few minutes."
                        VariantGap.Reason.FOLDER_UNAVAILABLE ->
                            "The $folder folder cannot be read right now. Check that the PC or storage it is on is connected."
                        VariantGap.Reason.NO_MATCH ->
                            if (stems) "No folder in $folder matches this song." else "No file in $folder matches this song."
                    },
                )
                if (gap.reason != VariantGap.Reason.NO_FOLDER && gap.expectedPath != null) {
                    Text(
                        "Expected inside $folder:\n${gap.expectedPath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (gap.candidates.isNotEmpty()) {
                    Text("Similar names were found. Tap one to use it:")
                    gap.candidates.forEach { candidate ->
                        OutlinedButton(onClick = { onAttach(candidate) }, modifier = Modifier.fillMaxWidth()) {
                            Text(candidate.relPath, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            when (gap.reason) {
                VariantGap.Reason.SCANNING -> Unit
                VariantGap.Reason.NO_FOLDER -> if (onManageFolders != null) {
                    TextButton(onClick = { onDismiss(); onManageFolders() }) { Text("Music folders") }
                }
                else -> TextButton(onClick = onRescan) { Text("Scan again") }
            }
        },
    )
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
    modifier: Modifier,
) {
    LazyColumn(modifier = modifier.testTag("practice-tools")) {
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

/** R18.4-05: the plain bar, or the waveform (always, while the practice tools are open). */
@Composable
private fun SeekBar(
    uiState: NowPlayingUiState,
    showWaveform: Boolean,
    onSeek: (Long) -> Unit,
    onMoveHandle: (LoopEdit.Handle, Long) -> Unit,
) {
    val duration = max(uiState.durationMs, 1L)
    val waveform = uiState.waveform
    val peaks = waveform.peaks
    if (showWaveform && peaks != null && peaks.bins > 0) {
        WaveformBar(
            peaks = peaks,
            positionMs = uiState.positionMs,
            durationMs = duration,
            loops = uiState.loops,
            activeLoopId = uiState.practiceState?.activeLoopId,
            markers = uiState.markers,
            lrSplit = waveform.lrSplit && peaks.channelCount > 1,
            fineScrub = waveform.fineScrub,
            onSeek = onSeek,
            pendingLoopA = uiState.pendingLoopA,
            pendingLoopB = uiState.pendingLoopB,
            onMoveHandle = onMoveHandle,
        )
    } else {
        SeekSlider(positionMs = uiState.positionMs, durationMs = duration, onSeek = onSeek)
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

internal fun formatMs(ms: Long): String {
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
