package dev.trackforge.player.core.data.waveform

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.common.WaveformPeaks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes a song to 8-bit min/max envelopes at [WaveformPeaks.PIXELS_PER_SECOND] (§11).
 * Failures return null so the seekbar can stay a plain bar.
 */
@Singleton
class WaveformGenerator @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun generate(
        uri: String,
        durationMs: Long,
        stereo: Boolean,
    ): WaveformPeaks? = withContext(Dispatchers.IO) {
        if (uri.isBlank() || durationMs <= 0L) return@withContext null
        try {
            decode(uri, durationMs, stereo)
        } catch (t: Throwable) {
            Timber.w(t, "Waveform generate failed for %s", uri)
            null
        }
    }

    private fun decode(uri: String, durationMs: Long, stereo: Boolean): WaveformPeaks? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            val track = selectAudioTrack(extractor) ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val srcCh = (if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2).coerceAtLeast(1)
            val sampleRate = (if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 48_000).coerceAtLeast(1)
            val outCh = if (stereo) 2 else 1
            val bins = WaveformPeaks.binCount(durationMs)
            val samplesPerBin = max(1, (sampleRate * durationMs) / (1000L * bins))
            val mins = Array(outCh) { FloatArray(bins) { 1f } }
            val maxs = Array(outCh) { FloatArray(bins) { -1f } }
            val counts = IntArray(outCh)
            var sampleIndex = 0L
            var bin = 0

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var safety = 0
            val maxSamples = sampleRate * durationMs / 1000L * srcCh

            while (!outputDone && safety++ < 200_000 && bin < bins) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex >= 0 -> {
                        if (info.size > 0) {
                            val out = codec.getOutputBuffer(outIndex)!!
                            val shortCount = info.size / 2
                            var i = 0
                            while (i < shortCount && bin < bins) {
                                val s = out.getShort(info.offset + i * 2) / 32768f
                                val ch = if (outCh == 1) 0 else (i % srcCh).coerceIn(0, 1)
                                mins[ch][bin] = min(mins[ch][bin], s)
                                maxs[ch][bin] = max(maxs[ch][bin], s)
                                counts[ch]++
                                i++
                                sampleIndex++
                                if (sampleIndex % (samplesPerBin * srcCh) == 0L) {
                                    bin++
                                    if (bin < bins) {
                                        for (c in 0 until outCh) {
                                            mins[c][bin] = 1f
                                            maxs[c][bin] = -1f
                                        }
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        if (sampleIndex >= maxSamples) outputDone = true
                    }
                }
            }

            val filled = (bin + 1).coerceAtMost(bins)
            val data = ByteArray(filled * 2 * outCh)
            for (b in 0 until filled) {
                for (c in 0 until outCh) {
                    val o = b * 2 * outCh + c * 2
                    var mn = mins[c][b]
                    var mx = maxs[c][b]
                    if (mn > mx) {
                        mn = 0f
                        mx = 0f
                    }
                    data[o] = WaveformPeaks.toByte(mn)
                    data[o + 1] = WaveformPeaks.toByte(mx)
                }
            }
            return WaveformPeaks(durationMs, WaveformPeaks.PIXELS_PER_SECOND, outCh, data)
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    private fun selectAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }
}
