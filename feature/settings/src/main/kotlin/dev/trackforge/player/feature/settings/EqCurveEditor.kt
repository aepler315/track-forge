package dev.trackforge.player.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.model.EqPreset

/**
 * Response curve with one draggable handle per band (§12 [R12-04], §19.5 Band editor).
 *
 * The curve is the sum of every band's biquad magnitude plus preamp, computed with the engine's
 * design math ([EqResponse]) at [engineRateHz], the live engine rate (48 kHz until a stream
 * reports one), so the plot and the R12-02 clamp flag match what plays. Horizontal drag sets a band's
 * frequency on a log axis; vertical drag sets gain (peak/shelf) or Q (LP/HP/notch). The numeric
 * band list below the curve is the accessible alternative ([R18.9-03]).
 *
 * [spectrumDb] is the hook for the optional live spectrum overlay (`eq.spectrumOverlay`), drawn
 * behind the curve as dB values on the same log grid; nothing feeds it yet (BN-083).
 */
@Composable
fun EqCurveEditor(
    preset: EqPreset,
    selectedBand: Int?,
    onSelect: (Int?) -> Unit,
    onDrag: (index: Int, freqHz: Float, gainDb: Float, q: Float?) -> Unit,
    modifier: Modifier = Modifier,
    spectrumDb: FloatArray? = null,
    engineRateHz: Int = EqResponse.DISPLAY_SAMPLE_RATE.toInt(),
) {
    val freqs = remember { EqResponse.logFrequencies(EqCurve.POINTS) }
    val rate = engineRateHz.takeIf { it > 0 }?.toDouble() ?: EqResponse.DISPLAY_SAMPLE_RATE
    val response = remember(preset.preampDb, preset.bands, rate) { EqCurve.responseDb(preset, freqs, rate) }
    val latestPreset by rememberUpdatedState(preset)
    var dragIndex by remember { mutableStateOf<Int?>(null) }
    var dragStartQ by remember { mutableStateOf(1f) }
    var dragStartY by remember { mutableStateOf(0f) }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val zeroColor = MaterialTheme.colorScheme.outline
    val curveColor = MaterialTheme.colorScheme.primary
    val handleColor = MaterialTheme.colorScheme.tertiary
    val selectedColor = MaterialTheme.colorScheme.error
    val disabledColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val spectrumColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)
    val clampedColor = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .semantics {
                contentDescription = "EQ response curve. Use the band list below for numeric entry."
            }
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val hit = EqCurve.hitTest(
                        latestPreset, pos.x, pos.y, size.width.toFloat(), size.height.toFloat(),
                        radiusPx = 28.dp.toPx(),
                    )
                    onSelect(hit)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val hit = EqCurve.hitTest(
                            latestPreset, pos.x, pos.y, size.width.toFloat(), size.height.toFloat(),
                            radiusPx = 28.dp.toPx(),
                        )
                        dragIndex = hit
                        if (hit != null) {
                            dragStartQ = latestPreset.bands[hit].q
                            dragStartY = pos.y
                            onSelect(hit)
                        }
                    },
                    onDragEnd = { dragIndex = null },
                    onDragCancel = { dragIndex = null },
                    onDrag = { change, _ ->
                        val i = dragIndex ?: return@detectDragGestures
                        change.consume()
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val x = change.position.x.coerceIn(0f, w)
                        val y = change.position.y.coerceIn(0f, h)
                        val (f, g) = EqCurve.valueAt(x, y, w, h)
                        val q = EqCurve.qAfterDrag(dragStartQ, change.position.y - dragStartY, h)
                        onDrag(i, f, g, q)
                    },
                )
            },
    ) {
        val w = size.width
        val h = size.height
        fun xOf(hz: Double) = (EqResponse.freqToFraction(hz) * w).toFloat()
        fun yOf(db: Double) = (EqResponse.gainToFraction(db, EqCurve.RANGE_DB) * h).toFloat()

        // Grid: decade-ish frequencies and 6 dB steps.
        EqCurve.GRID_HZ.forEach { hz ->
            val x = xOf(hz.toDouble())
            drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        }
        var db = -EqCurve.RANGE_DB
        while (db <= EqCurve.RANGE_DB) {
            val y = yOf(db)
            drawLine(if (db == 0.0) zeroColor else gridColor, Offset(0f, y), Offset(w, y), strokeWidth = if (db == 0.0) 2f else 1f)
            db += 6.0
        }

        // Clamp zone: centres above 0.45 × the live engine rate are clamped (R12-02 flag). At
        // 96 kHz the limit lies beyond the plotted range, so no line is drawn.
        EqCurve.clampZoneHz(engineRateHz)?.let { hz ->
            val clampX = xOf(hz)
            drawLine(clampedColor, Offset(clampX, 0f), Offset(clampX, h), strokeWidth = 1f)
        }

        spectrumDb?.takeIf { it.size >= 2 }?.let { spec ->
            val path = Path()
            spec.forEachIndexed { i, v ->
                val x = w * i / (spec.size - 1)
                val y = yOf(v.toDouble())
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            drawPath(path, spectrumColor)
        }

        val curve = Path()
        for (i in freqs.indices) {
            val x = xOf(freqs[i])
            val y = yOf(response[i].coerceIn(-EqCurve.RANGE_DB * 2, EqCurve.RANGE_DB * 2))
            if (i == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
        }
        drawPath(curve, curveColor, style = Stroke(width = 3.dp.toPx()))

        preset.bands.indices.forEach { i ->
            val band = preset.bands[i]
            val (fx, fy) = EqCurve.handleFraction(preset, i, sampleRate = rate)
            val center = Offset((fx * w).toFloat(), (fy * h).toFloat().coerceIn(0f, h))
            val color = when {
                i == selectedBand -> selectedColor
                !band.enabled -> disabledColor
                EqCurve.isClamped(band, engineRateHz) -> clampedColor
                else -> handleColor
            }
            drawCircle(color, radius = if (i == selectedBand) 9.dp.toPx() else 7.dp.toPx(), center = center)
            drawCircle(Color.White, radius = 2.dp.toPx(), center = center)
        }
    }
}
