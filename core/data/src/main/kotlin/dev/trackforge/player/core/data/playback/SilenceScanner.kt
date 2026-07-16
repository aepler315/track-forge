package dev.trackforge.player.core.data.playback

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.common.PlayWindowResolver
import dev.trackforge.player.core.common.SilenceMeasure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Measures leading/trailing silence inside a file region (§9).
 *
 * Uses MediaExtractor + MediaCodec (software path) for a short window at each end.
 * Failures return zero trim so playback still works.
 */
@Singleton
class SilenceScanner @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun measure(
        uri: String,
        regionStartMs: Long,
        regionEndMs: Long,
        thresholdDb: Float,
        maxTrimMs: Long,
    ): SilenceMeasure = withContext(Dispatchers.IO) {
        val regionLen = (regionEndMs - regionStartMs).coerceAtLeast(0L)
        if (regionLen <= 0L || maxTrimMs <= 0L) return@withContext SilenceMeasure()
        val scanMs = min(maxTrimMs, regionLen / 2).coerceAtLeast(0L)
        if (scanMs < WINDOW_MS) return@withContext SilenceMeasure()

        try {
            val leadPeaks = decodePeaks(
                uri = uri,
                fromMs = regionStartMs,
                durationMs = scanMs,
            )
            val trailPeaks = decodePeaks(
                uri = uri,
                fromMs = (regionEndMs - scanMs).coerceAtLeast(regionStartMs),
                durationMs = scanMs,
            )
            val lead = PlayWindowResolver.measureFromPeaks(
                windowPeaksLinear = leadPeaks,
                windowMs = WINDOW_MS,
                thresholdDb = thresholdDb,
                fromStart = true,
            ).coerceAtMost(scanMs)
            val trail = PlayWindowResolver.measureFromPeaks(
                windowPeaksLinear = trailPeaks,
                windowMs = WINDOW_MS,
                thresholdDb = thresholdDb,
                fromStart = false,
            ).coerceAtMost(scanMs)
            SilenceMeasure(leadMs = lead, trailMs = trail)
        } catch (t: Throwable) {
            Timber.w(t, "Silence scan failed for %s", uri)
            SilenceMeasure()
        }
    }

    /**
     * Decode [durationMs] starting at [fromMs]; return one linear RMS peak per [WINDOW_MS].
     */
    private fun decodePeaks(uri: String, fromMs: Long, durationMs: Long): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            val track = selectAudioTrack(extractor) ?: return floatArrayOf()
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return floatArrayOf()
            extractor.seekTo(fromMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val channelCount = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
                .coerceAtLeast(1)
            val sampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 48_000)
                .coerceAtLeast(1)
            val samplesPerWindow = ((sampleRate * WINDOW_MS) / 1000L).toInt().coerceAtLeast(1)
            val windowCount = ((durationMs + WINDOW_MS - 1) / WINDOW_MS).toInt().coerceAtLeast(1)
            val peaks = FloatArray(windowCount)
            var windowIndex = 0
            var windowSumSq = 0.0
            var windowSamples = 0
            var samplesSeen = 0L
            val maxSamples = (sampleRate * durationMs) / 1000L

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var safety = 0

            while (!outputDone && safety++ < 10_000 && samplesSeen < maxSamples) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)!!
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIndex, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    outIndex >= 0 -> {
                        if (info.size > 0 && info.presentationTimeUs >= fromMs * 1000L - 50_000L) {
                            val out = codec.getOutputBuffer(outIndex)!!
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            // PCM 16-bit interleaved
                            val shortCount = info.size / 2
                            var i = 0
                            while (i < shortCount && samplesSeen < maxSamples && windowIndex < windowCount) {
                                val s = out.getShort(info.offset + i * 2).toInt()
                                val sample = s / 32768f
                                // Peak via mono downmix: use every sample (all channels)
                                windowSumSq += (sample * sample).toDouble()
                                windowSamples++
                                if (windowSamples >= samplesPerWindow * channelCount) {
                                    val rms = sqrt(windowSumSq / windowSamples.coerceAtLeast(1))
                                    peaks[windowIndex] = max(peaks[windowIndex], rms.toFloat())
                                    windowIndex++
                                    windowSumSq = 0.0
                                    windowSamples = 0
                                }
                                i++
                                samplesSeen++
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                        if (samplesSeen >= maxSamples) outputDone = true
                    }
                }
            }
            if (windowSamples > 0 && windowIndex < windowCount) {
                val rms = sqrt(windowSumSq / windowSamples)
                peaks[windowIndex] = max(peaks[windowIndex], rms.toFloat())
            }
            return peaks
        } finally {
            try {
                codec?.stop()
            } catch (_: Throwable) {
            }
            try {
                codec?.release()
            } catch (_: Throwable) {
            }
            try {
                extractor.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun selectAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default

    companion object {
        const val WINDOW_MS = 50L
    }
}
