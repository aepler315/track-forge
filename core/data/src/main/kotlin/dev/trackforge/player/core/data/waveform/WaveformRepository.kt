package dev.trackforge.player.core.data.waveform

import dev.trackforge.player.core.common.WaveformPeaks
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

data class WaveformView(
    val peaks: WaveformPeaks? = null,
    val useWaveform: Boolean = false,
    val lrSplit: Boolean = false,
    val fineScrub: Boolean = true,
)

@Singleton
class WaveformRepository @Inject constructor(
    private val cache: WaveformCache,
    private val generator: WaveformGenerator,
    private val settings: SettingsRepository,
) {
    fun observe(song: Song?): Flow<WaveformView> = flow {
        val style = settings.observeValue(SettingsKeys.SEEKBAR_STYLE).first().ifBlank { "bar" }
        val lr = settings.observeValue(SettingsKeys.WAVEFORM_LR_SPLIT).first().toBooleanStrictOrNull() ?: false
        val fine = settings.observeValue(SettingsKeys.GESTURE_FINE_SCRUB).first().toBooleanStrictOrNull() ?: true
        emit(WaveformView(useWaveform = style == "waveform", lrSplit = lr, fineScrub = fine))
        emit(loadView(song))
    }

    suspend fun loadView(song: Song?): WaveformView {
        val style = settings.observeValue(SettingsKeys.SEEKBAR_STYLE).first().ifBlank { "bar" }
        val lr = settings.observeValue(SettingsKeys.WAVEFORM_LR_SPLIT).first().toBooleanStrictOrNull() ?: false
        val fine = settings.observeValue(SettingsKeys.GESTURE_FINE_SCRUB).first().toBooleanStrictOrNull() ?: true
        val use = style == "waveform"
        if (song == null) return WaveformView(useWaveform = use, lrSplit = lr, fineScrub = fine)
        val peaks = loadPeaks(song, stereo = lr)
        return WaveformView(peaks = peaks, useWaveform = use, lrSplit = lr, fineScrub = fine)
    }

    suspend fun loadPeaks(song: Song, stereo: Boolean): WaveformPeaks? {
        cache.get(song.id, song.fileMtime)?.let { cached ->
            if (!stereo || cached.channelCount == 2) return cached
        }
        val generated = generator.generate(song.docUri, song.durationMs.coerceAtLeast(1L), stereo) ?: return null
        val capMb = settings.observeValue(SettingsKeys.WAVEFORM_CACHE_MB).first().toIntOrNull()?.coerceIn(50, 2000) ?: 500
        cache.put(song.id, song.fileMtime, generated, maxBytes = capMb * 1024L * 1024L)
        return generated
    }

    suspend fun clearCache() = cache.clear()
}
