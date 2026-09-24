package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.common.LoopEdit
import dev.trackforge.player.core.common.WaveformPeaks
import dev.trackforge.player.core.common.WaveformSeek
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import kotlin.math.max

private val HandleAColor = Color(0xFF26A69A)
private val HandleBColor = Color(0xFFAB47BC)
private val ActiveLoopFill = Color(0x663F51B5)
private const val HandleHitPx = 24f

@Composable
fun WaveformBar(
    peaks: WaveformPeaks,
    positionMs: Long,
    durationMs: Long,
    loops: List<PracticeLoop>,
    activeLoopId: Long?,
    markers: List<PracticeMarker>,
    lrSplit: Boolean,
    fineScrub: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    pendingLoopA: Long? = null,
    pendingLoopB: Long? = null,
    onMoveHandle: ((LoopEdit.Handle, Long) -> Unit)? = null,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var panMs by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragOriginMs by remember { mutableLongStateOf(0L) }
    var dragOriginX by remember { mutableFloatStateOf(0f) }
    var dragOriginY by remember { mutableFloatStateOf(0f) }

    val duration = max(durationMs, peaks.durationMs).coerceAtLeast(1L)
    val active = loops.firstOrNull { it.id == activeLoopId }
    val regionA = active?.startMs ?: pendingLoopA
    val regionB = active?.endMs ?: pendingLoopB

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(if (lrSplit && peaks.channelCount > 1) 96.dp else 56.dp)
            .pointerInput(duration, zoom, panMs, regionA, regionB) {
                detectTapGestures { offset ->
                    val (start, end) = WaveformSeek.visibleWindow(duration, zoom, panMs)
                    val hit = if (onMoveHandle != null) {
                        LoopEdit.hitHandle(
                            offset.x,
                            size.width.toFloat(),
                            start,
                            end,
                            regionA,
                            regionB,
                            HandleHitPx,
                        )
                    } else {
                        null
                    }
                    if (hit == null) {
                        onSeek(WaveformSeek.msForX(offset.x, size.width.toFloat(), start, end))
                    }
                }
            }
            .pointerInput(duration, zoom, panMs, fineScrub, regionA, regionB) {
                var handle: LoopEdit.Handle? = null
                detectDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        val (start, end) = WaveformSeek.visibleWindow(duration, zoom, panMs)
                        handle = if (onMoveHandle != null) {
                            LoopEdit.hitHandle(
                                offset.x,
                                size.width.toFloat(),
                                start,
                                end,
                                regionA,
                                regionB,
                                HandleHitPx,
                            )
                        } else {
                            null
                        }
                        if (handle == null) {
                            dragOriginMs = WaveformSeek.msForX(offset.x, size.width.toFloat(), start, end)
                            dragOriginX = offset.x
                            dragOriginY = offset.y
                            onSeek(dragOriginMs)
                        }
                    },
                    onDragEnd = {
                        dragging = false
                        handle = null
                    },
                    onDragCancel = {
                        dragging = false
                        handle = null
                    },
                    onDrag = { change, _ ->
                        val (start, end) = WaveformSeek.visibleWindow(duration, zoom, panMs)
                        val grabbed = handle
                        if (grabbed != null && onMoveHandle != null) {
                            val ms = WaveformSeek.msForX(
                                change.position.x,
                                size.width.toFloat(),
                                start,
                                end,
                            )
                            onMoveHandle(grabbed, ms)
                        } else {
                            val span = (end - start).coerceAtLeast(1L)
                            val down = (change.position.y - dragOriginY).coerceAtLeast(0f)
                            val factor = WaveformSeek.fineScrubFactor(down, enabled = fineScrub)
                            val dx = change.position.x - dragOriginX
                            val deltaMs = ((dx / size.width) * span * factor).toLong()
                            onSeek((dragOriginMs + deltaMs).coerceIn(0L, duration))
                        }
                    },
                )
            }
            .pointerInput(duration) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    val nextZoom = (zoom * zoomChange).coerceIn(1f, 8f)
                    val (start, end) = WaveformSeek.visibleWindow(duration, zoom, panMs)
                    val span = (end - start).coerceAtLeast(1L)
                    val panDeltaMs = ((-pan.x / size.width) * span).toLong()
                    zoom = nextZoom
                    val nextSpan = WaveformSeek.visibleWindow(duration, nextZoom, 0L).let { it.second - it.first }
                    panMs = (panMs + panDeltaMs).coerceIn(0L, (duration - nextSpan).coerceAtLeast(0L))
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val (visStart, visEnd) = WaveformSeek.visibleWindow(duration, zoom, panMs)
        drawRect(Color(0xFF1A1A1A))

        loops.forEach { loop ->
            if (loop.id == activeLoopId) return@forEach
            val x0 = WaveformSeek.xForMs(loop.startMs, w, visStart, visEnd)
            val x1 = WaveformSeek.xForMs(loop.endMs, w, visStart, visEnd)
            drawRect(
                color = Color(loop.colorArgb).copy(alpha = 0.13f),
                topLeft = Offset(x0, 0f),
                size = Size((x1 - x0).coerceAtLeast(1f), h),
            )
        }

        if (regionA != null && regionB != null) {
            val x0 = WaveformSeek.xForMs(minOf(regionA, regionB), w, visStart, visEnd)
            val x1 = WaveformSeek.xForMs(maxOf(regionA, regionB), w, visStart, visEnd)
            val fill = if (active != null) {
                Color(active.colorArgb).copy(alpha = 0.40f)
            } else {
                ActiveLoopFill
            }
            drawRect(
                color = fill,
                topLeft = Offset(x0, 0f),
                size = Size((x1 - x0).coerceAtLeast(1f), h),
            )
        }

        val channels = if (lrSplit) peaks.channelCount.coerceAtLeast(1) else 1
        val laneH = h / channels
        val startBin = ((visStart * peaks.pixelsPerSecond) / 1000L).toInt().coerceIn(0, (peaks.bins - 1).coerceAtLeast(0))
        val endBin = ((visEnd * peaks.pixelsPerSecond) / 1000L).toInt().coerceIn(startBin + 1, peaks.bins)
        val visBins = (endBin - startBin).coerceAtLeast(1)
        val barW = (w / visBins).coerceAtLeast(1f)
        for (ch in 0 until channels) {
            val mid = laneH * ch + laneH / 2f
            val amp = laneH * 0.45f
            for (b in startBin until endBin) {
                val i = b - startBin
                val mn = peaks.minAt(b, ch) / 127f
                val mx = peaks.maxAt(b, ch) / 127f
                val top = mid - mx * amp
                val bot = mid - mn * amp
                drawRect(
                    color = Color(0xFF90CAF9),
                    topLeft = Offset(i * barW, top),
                    size = Size(barW, (bot - top).coerceAtLeast(1f)),
                )
            }
            if (channels > 1 && ch == 0) {
                drawLine(Color(0x33FFFFFF), Offset(0f, laneH), Offset(w, laneH), strokeWidth = 1f)
            }
        }

        markers.forEach { marker ->
            val x = WaveformSeek.xForMs(marker.positionMs, w, visStart, visEnd)
            if (x in 0f..w) {
                drawLine(Color(marker.colorArgb), Offset(x, 0f), Offset(x, h), strokeWidth = 2f)
            }
        }

        if (regionA != null) {
            drawAbHandle(WaveformSeek.xForMs(regionA, w, visStart, visEnd), h, HandleAColor)
        }
        if (regionB != null) {
            drawAbHandle(WaveformSeek.xForMs(regionB, w, visStart, visEnd), h, HandleBColor)
        }

        val playX = WaveformSeek.xForMs(positionMs, w, visStart, visEnd)
        if (playX in 0f..w) {
            drawLine(Color(0xFFFFFFFF), Offset(playX, 0f), Offset(playX, h), strokeWidth = 2f)
        }

        if (dragging) {
            val path = Path()
            path.moveTo(0f, h - 2f)
            path.lineTo(w, h - 2f)
            drawPath(path, Color(0x66FFFFFF), style = Stroke(width = 2f))
        }
    }
}

private fun DrawScope.drawAbHandle(x: Float, h: Float, color: Color) {
    if (x < -10f || x > size.width + 10f) return
    drawLine(color, Offset(x, 0f), Offset(x, h), strokeWidth = 3f)
    val cap = Path()
    cap.moveTo(x, 16f)
    cap.lineTo(x - 9f, 0f)
    cap.lineTo(x + 9f, 0f)
    cap.close()
    drawPath(cap, color)
}
