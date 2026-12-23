package dev.trackforge.player.core.data.waveform

import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** Optional scan-pipeline hook (§5 / §11): warm the waveform LRU after songs are committed. */
fun interface WaveformPregenerator {
    suspend fun pregenerate(songs: List<Song>)
}

@Singleton
class DefaultWaveformPregenerator @Inject constructor(
    private val repository: WaveformRepository,
    private val settings: SettingsRepository,
) : WaveformPregenerator {

    override suspend fun pregenerate(songs: List<Song>) {
        val mode = settings.observeValue(SettingsKeys.WAVEFORM_GENERATION).first()
        if (mode != MODE_PREGENERATE) return
        val stereo = settings.observeValue(SettingsKeys.WAVEFORM_LR_SPLIT).first()
            .toBooleanStrictOrNull() ?: false
        for (song in songs) {
            // Pre-generating would download the whole Plex library (BN-460); those stay on demand.
            if (PlexUris.isPlex(song.docUri)) continue
            if (song.missing || song.excluded || song.isCueSource || song.docUri.isBlank()) continue
            try {
                repository.loadPeaks(song, stereo)
            } catch (t: Throwable) {
                Timber.w(t, "Waveform pregenerate failed song=%s", song.id)
            }
        }
    }

    companion object {
        const val MODE_PREGENERATE = "pregenerate"
        const val MODE_ON_DEMAND = "on_demand"
    }
}
