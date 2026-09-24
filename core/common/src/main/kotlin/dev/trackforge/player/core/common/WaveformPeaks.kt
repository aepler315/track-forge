package dev.trackforge.player.core.common

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 8-bit min/max peak envelope at ~50 px/s (§11).
 *
 * Layout per bin: for each channel, signed min then max in −128…127.
 * Stereo L/R split stores channelCount=2 (L then R).
 */
data class WaveformPeaks(
    val durationMs: Long,
    val pixelsPerSecond: Int = PIXELS_PER_SECOND,
    val channelCount: Int = 1,
    val minMax: ByteArray,
) {
    val bins: Int get() = if (bytesPerBin <= 0) 0 else minMax.size / bytesPerBin
    val bytesPerBin: Int get() = 2 * channelCount.coerceAtLeast(1)

    fun minAt(bin: Int, channel: Int = 0): Int {
        val i = index(bin, channel)
        return if (i < 0) 0 else minMax[i].toInt()
    }

    fun maxAt(bin: Int, channel: Int = 0): Int {
        val i = index(bin, channel)
        return if (i < 0) 0 else minMax[i + 1].toInt()
    }

    fun encode(): ByteArray {
        val body = minMax
        val buf = ByteBuffer.allocate(HEADER_BYTES + body.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(MAGIC)
        buf.put(VERSION)
        buf.put(channelCount.coerceIn(1, 2).toByte())
        buf.putShort(pixelsPerSecond.coerceIn(1, 500).toShort())
        buf.putLong(durationMs.coerceAtLeast(0L))
        buf.putInt(bins)
        buf.put(body)
        return buf.array()
    }

    private fun index(bin: Int, channel: Int): Int {
        if (bin !in 0 until bins) return -1
        val ch = channel.coerceIn(0, channelCount - 1)
        return bin * bytesPerBin + ch * 2
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformPeaks) return false
        return durationMs == other.durationMs &&
            pixelsPerSecond == other.pixelsPerSecond &&
            channelCount == other.channelCount &&
            minMax.contentEquals(other.minMax)
    }

    override fun hashCode(): Int {
        var h = durationMs.hashCode()
        h = 31 * h + pixelsPerSecond
        h = 31 * h + channelCount
        h = 31 * h + minMax.contentHashCode()
        return h
    }

    companion object {
        const val PIXELS_PER_SECOND = 50
        const val HEADER_BYTES = 4 + 1 + 1 + 2 + 8 + 4
        private val MAGIC = byteArrayOf('T'.code.toByte(), 'F'.code.toByte(), 'W'.code.toByte(), 'F'.code.toByte())
        private const val VERSION: Byte = 1

        fun binCount(durationMs: Long, pixelsPerSecond: Int = PIXELS_PER_SECOND): Int =
            ((durationMs.coerceAtLeast(0L) * pixelsPerSecond.coerceAtLeast(1) + 999L) / 1000L)
                .toInt()
                .coerceAtLeast(1)

        fun decode(bytes: ByteArray): WaveformPeaks? {
            if (bytes.size < HEADER_BYTES) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            buf.get(magic)
            if (!magic.contentEquals(MAGIC)) return null
            val version = buf.get()
            if (version != VERSION) return null
            val channels = buf.get().toInt().coerceIn(1, 2)
            val pps = buf.short.toInt().coerceAtLeast(1)
            val duration = buf.long.coerceAtLeast(0L)
            val bins = buf.int.coerceAtLeast(0)
            val need = bins * 2 * channels
            if (bins <= 0 || buf.remaining() < need) return null
            val data = ByteArray(need)
            buf.get(data)
            return WaveformPeaks(durationMs = duration, pixelsPerSecond = pps, channelCount = channels, minMax = data)
        }

        /**
         * [mins]/[maxs] are linear −1…+1, one value per bin (mono).
         */
        fun fromMonoEnvelopes(
            durationMs: Long,
            mins: FloatArray,
            maxs: FloatArray,
            pixelsPerSecond: Int = PIXELS_PER_SECOND,
        ): WaveformPeaks {
            val n = min(mins.size, maxs.size).coerceAtLeast(1)
            val data = ByteArray(n * 2)
            for (i in 0 until n) {
                data[i * 2] = toByte(mins[i])
                data[i * 2 + 1] = toByte(maxs[i])
            }
            return WaveformPeaks(durationMs, pixelsPerSecond, 1, data)
        }

        fun toByte(linear: Float): Byte {
            val v = (linear.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(-128, 127)
            return v.toByte()
        }
    }
}

/** Seek mapping + fine-scrub (§18.4). */
object WaveformSeek {

    fun msForX(x: Float, widthPx: Float, startMs: Long, endMs: Long): Long {
        if (widthPx <= 0f) return startMs
        val t = (x / widthPx).coerceIn(0f, 1f)
        val span = (endMs - startMs).coerceAtLeast(0L)
        return startMs + (t * span).toLong()
    }

    fun xForMs(ms: Long, widthPx: Float, startMs: Long, endMs: Long): Float {
        val span = (endMs - startMs).coerceAtLeast(1L)
        return ((ms - startMs).toFloat() / span.toFloat()) * widthPx
    }

    fun visibleWindow(durationMs: Long, zoom: Float, panMs: Long): Pair<Long, Long> {
        val dur = durationMs.coerceAtLeast(1L)
        val z = zoom.coerceIn(1f, 8f)
        val span = max(1L, (dur / z).toLong())
        val start = panMs.coerceIn(0L, (dur - span).coerceAtLeast(0L))
        return start to (start + span)
    }

    /** Pull-down while dragging reduces horizontal seek gain. */
    fun fineScrubFactor(downPx: Float, thresholdPx: Float = 48f, enabled: Boolean = true): Float {
        if (!enabled) return 1f
        val d = downPx.coerceAtLeast(0f)
        return (thresholdPx / (thresholdPx + d)).coerceIn(0.05f, 1f)
    }
}
