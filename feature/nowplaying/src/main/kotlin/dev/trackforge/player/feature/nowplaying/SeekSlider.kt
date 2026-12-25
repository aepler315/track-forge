package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * The plain Now Playing seek bar (shown when no waveform is drawn).
 *
 * A tap seeks to the tapped x, computed here (BN-282). Material3's Slider resolves a tap from an
 * offset its press coroutine stores; Compose 1.7 starts that coroutine only after a reset job
 * runs, so when the up arrives first (a quick tap, or any tap while the main thread is busy) the
 * Slider reports the value of the user's previous gesture instead. For a playback position,
 * which moves on its own, that seeks back to the last seek point: on tf35, 3 of 14 quick taps
 * did. Drags still go to the Slider, which handles them correctly, as does accessibility.
 *
 * The bar is always laid out left to right (§18.11 [R18.11-02]: the seekbar is exempt from RTL
 * mirroring). That also keeps the Slider's drags and this tap path on the same axis (BN-286).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekSlider(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = max(durationMs, 1L)
    val currentOnSeek by rememberUpdatedState(onSeek)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(
            value = positionMs.coerceIn(0L, duration).toFloat(),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..duration.toFloat(),
            thumb = {
                Box(Modifier.size(SeekThumbWidth).background(MaterialTheme.colorScheme.primary, CircleShape))
            },
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state,
                    modifier = Modifier.height(4.dp),
                    drawStopIndicator = null,
                    thumbTrackGapSize = 0.dp,
                    trackInsideCornerSize = 0.dp,
                )
            },
            modifier = modifier
                .seekOnTap(duration) { currentOnSeek(it) }
                .semantics {
                    contentDescription = "Position"
                    stateDescription = "${formatMs(positionMs)} of ${formatMs(durationMs)}"
                },
        )
    }
}

/** The thumb's width; the track runs between its two half-widths. */
internal val SeekThumbWidth = 16.dp

/** The position for a tap at [x] on a slider [width] px wide whose thumb is [thumbPx] wide. */
internal fun seekMsForTap(x: Float, width: Float, thumbPx: Float, durationMs: Long): Long {
    val track = width - thumbPx
    if (track <= 0f || durationMs <= 0L) return 0L
    val fraction = ((x - thumbPx / 2f) / track).coerceIn(0f, 1f)
    return (fraction * durationMs).toLong()
}

/**
 * Takes taps (down and up within touch slop) away from the Slider: it consumes the up in the
 * Initial pass, so the Slider's tap detector sees a cancelled press and never reports its stale
 * value, and seeks to the tap's own position. Anything that moves past slop is left to the
 * Slider's drag handling untouched.
 */
internal fun Modifier.seekOnTap(durationMs: Long, onSeek: (Long) -> Unit): Modifier =
    this.then(
        Modifier.pointerInput(durationMs) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val slop = viewConfiguration.touchSlop
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.size > 1) return@awaitEachGesture
                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (change.changedToUpIgnoreConsumed()) {
                        change.consume()
                        onSeek(
                            seekMsForTap(
                                x = change.position.x,
                                width = size.width.toFloat(),
                                thumbPx = SeekThumbWidth.toPx(),
                                durationMs = durationMs,
                            ),
                        )
                        return@awaitEachGesture
                    }
                    if ((change.position - down.position).getDistance() > slop) return@awaitEachGesture
                }
            }
        },
    )
