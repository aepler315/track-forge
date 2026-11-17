package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Live DSP re-apply (§19.4 / §19.5 / §12 R12-24): any change to a setting that feeds
 * [PlaybackDspBuilder] re-applies DSP for the current song (with its live practice state)
 * after a short debounce, instead of waiting for the next track.
 *
 * Stream-level settings are not handled here: the sample-rate policy is re-evaluated by
 * [OutputRouteController], and AAudio mode / buffer size / resampler quality have no engine
 * consumer yet (registry availability = planned).
 */
@Singleton
class DspSettingsObserver @Inject constructor(
    private val settings: SettingsRepository,
    private val playback: PlaybackController,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            changes(settings).collect {
                try {
                    playback.reapplyDsp()
                } catch (t: Throwable) {
                    Timber.e(t, "Live DSP re-apply failed")
                }
            }
        }
    }

    companion object {
        const val DEBOUNCE_MS = 30L

        /** Every settings key read by [PlaybackDspBuilder.build] (directly or via the preset stores). */
        val DSP_KEYS: List<String> = listOf(
            "audio.replayGainMode",
            "audio.rgPreampDb",
            "audio.noRgPreampDb",
            "audio.clipProtection",
            "audio.r128Support",
            "audio.limiter",
            "audio.limiterCeilingDb",
            "audio.dither",
            "audio.bitDepth",
            "eq.enabled",
            EqPresetStore.WORKING_KEY,
            EqPresetStore.LIBRARY_KEY,
            "reverb.enabled",
            ReverbPresetStore.WORKING_KEY,
            ReverbPresetStore.LIBRARY_KEY,
            OutputProfileStore.KEY,
            SettingsKeys.PER_DEVICE_RULES,
            SettingsKeys.FORMANT_PRESERVE,
        )

        /**
         * Emits once per (debounced) change of any [DSP_KEYS] value. The initial snapshot is
         * dropped: prepare already applied DSP for it.
         */
        @OptIn(FlowPreview::class)
        fun changes(settings: SettingsRepository, debounceMs: Long = DEBOUNCE_MS): Flow<Unit> =
            combine(DSP_KEYS.map { settings.observeValue(it) }) { values -> values.toList() }
                .distinctUntilChanged()
                .drop(1)
                .debounce(debounceMs)
                .map { }
    }
}
