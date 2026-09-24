package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.common.MiniPlayer

/** Persistent mini-player above the tab bar (§18.6). */
@Composable
fun MiniPlayerBar(
    onExpand: () -> Unit,
    currentRoute: String? = null,
    viewModel: MiniPlayerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    if (!MiniPlayer.visible(uiState.song != null, currentRoute)) return
    val song = uiState.song ?: return
    MiniPlayerBarContent(
        title = song.title ?: song.fileName,
        artist = song.artist ?: "Unknown artist",
        artModel = ArtSource.coilModel(song.artSource),
        isPlaying = uiState.isPlaying,
        progress = MiniPlayer.progress(uiState.positionMs, uiState.durationMs),
        badge = MiniPlayer.badge(uiState.variantMode.name, uiState.stemsAltered),
        onExpand = onExpand,
        onStop = viewModel::stop,
        onToggle = viewModel::togglePlayPause,
        onNext = viewModel::skipToNext,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MiniPlayerBarContent(
    title: String,
    artist: String,
    artModel: String?,
    isPlaying: Boolean,
    progress: Float,
    badge: String?,
    onExpand: () -> Unit,
    onStop: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 4.dp) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(onExpand, onStop) {
                            awaitEachGesture {
                                awaitFirstDown()
                                var dx = 0f
                                var dy = 0f
                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: break
                                    if (change.pressed) {
                                        val delta = change.positionChange()
                                        dx += delta.x
                                        dy += delta.y
                                        if (delta.x != 0f || delta.y != 0f) change.consume()
                                    }
                                    val released = event.changes.none { it.pressed }
                                } while (!released)
                                when (MiniPlayer.swipe(dx, dy)) {
                                    MiniPlayer.Swipe.Expand -> onExpand()
                                    MiniPlayer.Swipe.Stop -> onStop()
                                    MiniPlayer.Swipe.Ignore -> Unit
                                }
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (artModel != null) {
                            AsyncImage(
                                model = artModel,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                            )
                        } else {
                            Icon(Icons.Default.MusicNote, contentDescription = null)
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.basicMarquee(),
                        )
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.basicMarquee(),
                        )
                    }
                    if (badge != null) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    }
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next")
                }
            }
        }
    }
}
