package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import dev.trackforge.player.core.common.SongRating
import dev.trackforge.player.core.data.art.SongArt
import dev.trackforge.player.core.common.SleepTimer
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode

/** What the Now Playing controls do; the layout itself knows no view model. */
internal data class NowPlayingActions(
    val onMinimize: () -> Unit = {},
    val onOpenContext: () -> Unit = {},
    val onIncognito: (Boolean) -> Unit = {},
    /** A segment that has its variant. */
    val onVariant: (VariantMode) -> Unit = {},
    /** A segment without one: say why (BN-465). */
    val onMissingVariant: (VariantMode) -> Unit = {},
    val onMixer: () -> Unit = {},
    val onFavorite: () -> Unit = {},
    val onStar: (Int) -> Unit = {},
    val onSeek: (Long) -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onToggle: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onToggleShuffle: () -> Unit = {},
    val onShuffleMode: (ShuffleMode) -> Unit = {},
    val onCycleRepeat: () -> Unit = {},
    val onJumpBack: () -> Unit = {},
    val onTogglePractice: () -> Unit = {},
    val onToggleSleep: () -> Unit = {},
    val onSleepMinutes: (Int) -> Unit = {},
    val onCancelSleep: () -> Unit = {},
    val onOpenEq: () -> Unit = {},
    val onOpenQueue: () -> Unit = {},
)

internal data class SleepState(val running: Boolean = false, val remainingMs: Long = 0L) {
    val label: String
        get() = when {
            !running -> "Sleep"
            remainingMs > 0L -> SleepTimer.formatRemaining(remainingMs)
            else -> "Song end"
        }
}

/** R18.4-11: how the controls share the window. Nothing on this screen scrolls as a whole. */
internal data class NowPlayingFit(
    /** Two panes: art (or practice tools) beside the controls. */
    val twoPane: Boolean,
    /** The secondary row and the tech readout move to the overflow menu. */
    val compactControls: Boolean,
    /** Title and artist share one line. */
    val oneLineTitle: Boolean,
) {
    companion object {
        fun of(width: Dp, height: Dp, fontScale: Float): NowPlayingFit {
            val twoPane = width > height && width >= 520.dp
            return NowPlayingFit(
                twoPane = twoPane,
                compactControls = height < 640.dp || fontScale >= 1.3f,
                oneLineTitle = height < 420.dp && fontScale >= 1.3f,
            )
        }
    }
}

/** The smallest art worth its space; below it the cover is a thumbnail beside the title. */
private val MIN_ART = 160.dp
internal val THUMBNAIL = 56.dp

/**
 * Now Playing layout (§18.4, BN-466): art or practice tools take whatever the controls leave.
 *
 * @param art the art zone (cover or lyrics, with its gestures), given a square.
 * @param practice the practice tools, given the whole art area.
 * @param seekBar the bar or waveform.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NowPlayingLayout(
    uiState: NowPlayingUiState,
    actions: NowPlayingActions,
    showPractice: Boolean,
    sleep: SleepState,
    showMinimize: Boolean,
    art: @Composable (Modifier) -> Unit,
    practice: @Composable (Modifier) -> Unit,
    seekBar: @Composable () -> Unit,
) {
    val song = uiState.currentSong
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .background(
                Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    0.55f to Color.Transparent,
                ),
            ),
    ) {
        val fit = NowPlayingFit.of(maxWidth, maxHeight, LocalDensity.current.fontScale)
        val secondaryRow = uiState.chrome.secondaryRow && !fit.compactControls
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            topBar = { TopRow(uiState, actions, showMinimize, showPractice, sleep, toolsInMenu = song != null && !secondaryRow) },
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

            var artFits by remember { mutableStateOf(true) }
            val density = LocalDensity.current
            val stage: @Composable (Modifier) -> Unit = { modifier ->
                Box(
                    modifier = modifier.onSizeChanged { size ->
                        artFits = with(density) { minOf(size.width, size.height) >= MIN_ART.roundToPx() }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    if (showPractice) {
                        practice(Modifier.fillMaxSize())
                    } else if (artFits) {
                        // The height decides in portrait on short phones, the width on tall ones.
                        art(Modifier.sizeIn(maxWidth = 560.dp, maxHeight = 560.dp).aspectRatio(1f))
                    }
                }
            }
            val controls: @Composable () -> Unit = {
                uiState.playbackError?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                VariantRow(uiState, actions)
                Spacer(Modifier.height(if (fit.compactControls) 4.dp else 16.dp))
                TitleRow(uiState, song, actions, thumbnail = showPractice || !artFits, oneLine = fit.oneLineTitle)
                Spacer(Modifier.height(if (fit.compactControls) 0.dp else 8.dp))
                seekBar()
                TimeRow(uiState, showTech = !fit.compactControls)
                Transport(uiState, actions, compact = fit.compactControls)
                if (secondaryRow) SecondaryRow(showPractice, sleep, actions)
            }

            if (fit.twoPane) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    stage(Modifier.weight(1f).fillMaxHeight().padding(bottom = 8.dp))
                    Column(
                        modifier = Modifier.weight(1f).widthIn(max = 560.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { controls() }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    stage(Modifier.weight(1f).fillMaxWidth().padding(vertical = if (fit.compactControls) 4.dp else 16.dp))
                    controls()
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopRow(
    uiState: NowPlayingUiState,
    actions: NowPlayingActions,
    showMinimize: Boolean,
    showPractice: Boolean,
    sleep: SleepState,
    toolsInMenu: Boolean,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showMinimize) {
            IconButton(onClick = actions.onMinimize) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Minimize")
            }
        } else {
            Spacer(Modifier.width(48.dp))
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = "Open", onClick = actions.onOpenContext),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = uiState.playingFrom,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "More options")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                @Composable
                fun item(text: String, onClick: () -> Unit) =
                    DropdownMenuItem(text = { Text(text) }, onClick = { menuOpen = false; onClick() })
                if (toolsInMenu) {
                    item(if (showPractice) "Hide practice tools" else "Practice tools", actions.onTogglePractice)
                    item("Jump back", actions.onJumpBack)
                    item(if (sleep.running) "Stop sleep timer (${sleep.label})" else "Sleep timer", actions.onToggleSleep)
                    item("Equalizer", actions.onOpenEq)
                    item("Queue", actions.onOpenQueue)
                }
                if (toolsInMenu && uiState.techReadout.isNotEmpty()) {
                    Text(
                        uiState.techReadout,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                DropdownMenuItem(
                    text = { Text("Incognito session") },
                    trailingIcon = { Switch(checked = uiState.incognito, onCheckedChange = actions.onIncognito) },
                    onClick = { actions.onIncognito(!uiState.incognito) },
                )
            }
        }
    }
}

/** The cover, or a note on a tinted square while there is none (or it is still loading). */
@Composable
internal fun Cover(song: Song, modifier: Modifier = Modifier, noteSize: Dp = 96.dp) {
    val model = SongArt.model(song)
    var loaded by remember(model) { mutableStateOf(false) }
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(noteSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = "Album art",
                modifier = Modifier.fillMaxSize(),
                onState = { loaded = it is AsyncImagePainter.State.Success },
            )
        }
    }
}

/** §10 / R18.4-03 variant pill, with the mixer beside it in Stems mode. */
@Composable
private fun VariantRow(uiState: NowPlayingUiState, actions: NowPlayingActions) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        VariantPill(
            currentMode = uiState.variantMode,
            hasInstrumental = uiState.hasInstrumental,
            hasStems = uiState.hasStems,
            onModeSelected = actions.onVariant,
            onMissing = actions.onMissingVariant,
            modifier = Modifier.weight(1f),
        )
        if (uiState.variantMode == VariantMode.STEMS && uiState.hasStems) {
            IconButton(
                onClick = actions.onMixer,
                modifier = Modifier.semantics { if (uiState.stemsAltered) stateDescription = "Mix changed" },
            ) {
                BadgedBox(badge = { if (uiState.stemsAltered) Badge() }) {
                    Icon(Icons.Default.Tune, contentDescription = "Mixer")
                }
            }
        }
    }
    // R18.4-03: a fallback is said in words, not only by the pill.
    val missing = when {
        uiState.variantMode == VariantMode.INST && !uiState.hasInstrumental -> "No instrumental: playing Main"
        uiState.variantMode == VariantMode.STEMS && !uiState.hasStems -> "No stems: playing Main"
        else -> null
    }
    if (missing != null) {
        Text(
            missing,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Main | Inst | Stems. A missing variant looks different (help icon, dimmer label) and stays
 * tappable: [onMissing] explains it. Before BN-465 it was disabled but drawn like the others.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VariantPill(
    currentMode: VariantMode,
    hasInstrumental: Boolean,
    hasStems: Boolean,
    onModeSelected: (VariantMode) -> Unit,
    onMissing: (VariantMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Large text needs the whole segment; the label then carries the state (line-through).
    val showIcons = LocalDensity.current.fontScale < 1.3f
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        VariantMode.entries.forEachIndexed { index, mode ->
            val available = when (mode) {
                VariantMode.MAIN -> true
                VariantMode.INST -> hasInstrumental
                VariantMode.STEMS -> hasStems
            }
            SegmentedButton(
                selected = currentMode == mode,
                onClick = { if (available) onModeSelected(mode) else onMissing(mode) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = VariantMode.entries.size),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { if (!available) stateDescription = "Not available for this song. Tap to see why" },
                icon = {
                    if (!showIcons) {
                        Unit
                    } else if (available) {
                        SegmentedButtonDefaults.Icon(currentMode == mode)
                    } else {
                        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                },
                colors = if (available) {
                    SegmentedButtonDefaults.colors(inactiveContainerColor = Color.Transparent)
                } else {
                    SegmentedButtonDefaults.colors(
                        inactiveContainerColor = Color.Transparent,
                        inactiveContentColor = MaterialTheme.colorScheme.outline,
                    )
                },
                label = {
                    Text(
                        text = when (mode) {
                            VariantMode.MAIN -> "Main"
                            VariantMode.INST -> "Inst"
                            VariantMode.STEMS -> "Stems"
                        },
                        style = if (showIcons) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                        textDecoration = if (!available && !showIcons) TextDecoration.LineThrough else null,
                        maxLines = 1,
                        // Rather into the segment's own padding than a lost last letter.
                        softWrap = false,
                        overflow = TextOverflow.Visible,
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TitleRow(uiState: NowPlayingUiState, song: Song, actions: NowPlayingActions, thumbnail: Boolean, oneLine: Boolean) {
    // A fixed minimum height: showing the thumbnail must not change the space left for the art.
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = THUMBNAIL), verticalAlignment = Alignment.CenterVertically) {
        if (thumbnail) {
            Cover(song, Modifier.size(THUMBNAIL).clip(RoundedCornerShape(8.dp)), noteSize = 28.dp)
            Spacer(Modifier.width(12.dp))
        }
        val title = song.title ?: song.fileName
        val artist = song.artist ?: "Unknown Artist"
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (oneLine) "$title · $artist" else title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.basicMarquee(),
            )
            if (!oneLine) {
                Text(
                    text = listOfNotNull(artist, song.album?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (uiState.showRating) RatingButton(song.rating, actions.onStar)
        if (uiState.showFavorite) {
            IconButton(onClick = actions.onFavorite) {
                Icon(
                    if (song.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (song.favorite) "Remove from favorites" else "Favorite",
                    tint = if (song.favorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** One star that shows the rating and opens the five to change it. */
@Composable
private fun RatingButton(rating: Int, onStar: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val rated = (1..SongRating.STARS).any { SongRating.fill(it, rating) != SongRating.Fill.EMPTY }
    val stars = (1..SongRating.STARS).sumOf {
        when (SongRating.fill(it, rating)) {
            SongRating.Fill.FULL -> 1.0
            SongRating.Fill.HALF -> 0.5
            SongRating.Fill.EMPTY -> 0.0
        }
    }.toString().removeSuffix(".0")
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.semantics { stateDescription = if (rated) "$stars of ${SongRating.STARS} stars" else "Not rated" },
        ) {
            Icon(
                if (rated) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Rating",
                tint = if (rated) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Row {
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
    }
}

/** Position, the R18.4-08 tech readout, duration. */
@Composable
private fun TimeRow(uiState: NowPlayingUiState, showTech: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val style = MaterialTheme.typography.labelMedium
        Text(formatMs(uiState.positionMs), style = style)
        // Always there to push the duration to the end; without text it is not announced.
        if (!showTech || uiState.techReadout.isEmpty()) Spacer(Modifier.weight(1f)) else Text(
            text = uiState.techReadout,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(formatMs(uiState.durationMs), style = style)
    }
}

/** R18.4-06: five controls with Play in the middle. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Transport(uiState: NowPlayingUiState, actions: NowPlayingActions, compact: Boolean) {
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 8.dp).testTag("transport"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var shuffleMenu by remember { mutableStateOf(false) }
        Box {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .combinedClickable(
                        role = Role.Button,
                        onLongClickLabel = "Choose shuffle mode",
                        onLongClick = { shuffleMenu = true },
                        onClick = actions.onToggleShuffle,
                    )
                    .semantics { stateDescription = if (uiState.shuffleMode != ShuffleMode.OFF) "On" else "Off" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (uiState.shuffleMode != ShuffleMode.OFF) on else off,
                )
            }
            DropdownMenu(expanded = shuffleMenu, onDismissRequest = { shuffleMenu = false }) {
                listOf(
                    "Songs" to ShuffleMode.SONGS,
                    "Album blocks" to ShuffleMode.ALBUM_BLOCKS,
                    "Artist blocks" to ShuffleMode.ARTIST_BLOCKS,
                    "Within context" to ShuffleMode.WITHIN_CONTEXT,
                ).forEach { (label, mode) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { shuffleMenu = false; actions.onShuffleMode(mode) })
                }
            }
        }
        IconButton(onClick = actions.onPrevious, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(36.dp))
        }
        FilledIconButton(onClick = actions.onToggle, modifier = Modifier.size(if (compact) 64.dp else 72.dp)) {
            Icon(
                if (uiState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (uiState.isPlaying) "Pause" else "Play",
                modifier = Modifier.size(40.dp),
            )
        }
        IconButton(onClick = actions.onNext, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Filled.SkipNext, contentDescription = "Next", modifier = Modifier.size(36.dp))
        }
        IconButton(
            onClick = actions.onCycleRepeat,
            modifier = Modifier.semantics {
                stateDescription = when (uiState.repeatMode) {
                    RepeatMode.OFF -> "Off"
                    RepeatMode.ONE -> "This song"
                    else -> "Queue"
                }
            },
        ) {
            Icon(
                if (uiState.repeatMode == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                contentDescription = "Repeat",
                tint = if (uiState.repeatMode != RepeatMode.OFF) on else off,
            )
        }
    }
}

/** R18.4-07 (`ui.npSecondaryRow`): jump back · practice · sleep timer · EQ · queue, each with its name. */
@Composable
private fun SecondaryRow(practiceOn: Boolean, sleep: SleepState, actions: NowPlayingActions) {
    var sleepMenu by remember { mutableStateOf(false) }
    Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        val cell = Modifier.weight(1f)
        Tool(Icons.Default.Replay, "Jump back", "Jump back", cell, onClick = actions.onJumpBack)
        Tool(
            Icons.Default.FitnessCenter,
            "Practice",
            if (practiceOn) "Hide practice tools" else "Show practice tools",
            cell,
            active = practiceOn,
            onClick = actions.onTogglePractice,
        )
        Box(cell) {
            Tool(
                Icons.Default.Bedtime,
                sleep.label,
                "Sleep timer",
                Modifier.fillMaxWidth(),
                active = sleep.running,
                onLongClick = { sleepMenu = true },
                onClick = actions.onToggleSleep,
            )
            DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
                SleepTimer.PRESETS_MIN.forEach { minutes ->
                    DropdownMenuItem(text = { Text("$minutes min") }, onClick = { sleepMenu = false; actions.onSleepMinutes(minutes) })
                }
                if (sleep.running) {
                    DropdownMenuItem(text = { Text("Cancel") }, onClick = { sleepMenu = false; actions.onCancelSleep() })
                }
            }
        }
        Tool(Icons.Default.Equalizer, "EQ", "Equalizer", cell, onClick = actions.onOpenEq)
        Tool(Icons.AutoMirrored.Filled.QueueMusic, "Queue", "Queue", cell, onClick = actions.onOpenQueue)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tool(
    icon: ImageVector,
    label: String,
    description: String,
    modifier: Modifier,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = if (onLongClick != null) "Choose a time" else null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .heightIn(min = 52.dp)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            modifier = Modifier.semantics { contentDescription = description },
        )
    }
}
