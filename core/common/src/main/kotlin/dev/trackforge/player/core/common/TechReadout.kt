package dev.trackforge.player.core.common

import java.util.Locale
import kotlin.math.abs

/**
 * §18.4 Now Playing tech readout:
 * `FLAC 24/96 → 24/96 · EQ · RG · ×0.85` (source → output, active processors, tempo if ≠1).
 */
object TechReadout {

    fun line(
        codec: String?,
        sourceBitDepth: Int?,
        sourceHz: Int?,
        outputBitDepth: Int?,
        outputHz: Int?,
        eq: Boolean,
        rg: Boolean,
        tempoRatio: Float,
    ): String {
        val srcFmt = formatPair(sourceBitDepth, sourceHz)
        val outDepth = outputBitDepth?.takeIf { it > 0 } ?: sourceBitDepth
        val outHz = outputHz?.takeIf { it > 0 } ?: sourceHz
        val dstFmt = formatPair(outDepth, outHz)
        val head = buildString {
            val name = codec?.trim()?.takeIf { it.isNotEmpty() }
            if (name != null) append(name)
            if (srcFmt != null) {
                if (isNotEmpty()) append(' ')
                append(srcFmt)
            }
            if (dstFmt != null) {
                if (isNotEmpty()) append(" → ")
                append(dstFmt)
            }
        }
        val bits = ArrayList<String>(4)
        if (head.isNotEmpty()) bits += head
        if (eq) bits += "EQ"
        if (rg) bits += "RG"
        if (abs(tempoRatio - 1f) >= 0.005f) bits += "×${formatTempo(tempoRatio)}"
        return bits.joinToString(" · ")
    }

    private fun formatPair(bitDepth: Int?, hz: Int?): String? {
        val depth = bitDepth?.takeIf { it > 0 }?.toString()
        val rate = hz?.takeIf { it > 0 }?.let { khz(it) }
        return when {
            depth != null && rate != null -> "$depth/$rate"
            depth != null -> depth
            rate != null -> rate
            else -> null
        }
    }

    fun khz(hz: Int): String {
        if (hz <= 0) return ""
        return if (hz % 1000 == 0) (hz / 1000).toString()
        else String.format(Locale.US, "%.1f", hz / 1000.0)
    }

    fun formatTempo(ratio: Float): String {
        val s = String.format(Locale.US, "%.2f", ratio)
        return s.trimEnd('0').trimEnd('.')
    }
}
