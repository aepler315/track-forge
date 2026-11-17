package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.AudioEngine
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On audio route change (§8.6 / §12 R12-24): resolve the active [OutputProfile] (device-rule
 * binding first, R12-19), re-apply DSP through [PlaybackController.reapplyDsp] (so practice
 * tempo/pitch survive), and rebuild the Oboe stream at the sample-rate policy while preserving
 * play position.
 *
 * Also owns live re-evaluation of the sample-rate policy (global `audio.sampleRate`, profile
 * overrides, device-rule bindings): the stream is rebuilt only when the forced rate changes.
 */
@Singleton
class OutputRouteController @Inject constructor(
    private val monitor: AudioRouteMonitor,
    private val profiles: OutputProfileStore,
    private val dspBuilder: PlaybackDspBuilder,
    private val audioEngine: AudioEngine,
    private val playback: PlaybackController,
    private val dspSettingsObserver: DspSettingsObserver,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val reverbPresets: ReverbPresetStore,
) {
    private var started = false
    private val applyLock = Mutex()
    private var appliedRateHz: Int? = null
    private var hasAppliedRate = false

    fun start() {
        if (started) return
        started = true
        monitor.start()
        scope.launch {
            try {
                profiles.migrateLegacyStorage()
            } catch (t: Throwable) {
                Timber.e(t, "Output profile migration failed")
            }
            try {
                reverbPresets.migrateLegacyStorage()
            } catch (t: Throwable) {
                Timber.e(t, "Reverb preset migration failed")
            }
            onRouteChanged(monitor.deviceKey.value)
            // StateFlow already distinct; drop the initial emission we just handled.
            monitor.deviceKey
                .drop(1)
                .collect { key -> onRouteChanged(key) }
        }
        scope.launch {
            combine(
                settings.observeValue("audio.sampleRate"),
                settings.observeValue(OutputProfileStore.KEY),
                settings.observeValue(SettingsKeys.PER_DEVICE_RULES),
            ) { _, _, _ -> }
                .drop(1)
                .collect { onSampleRatePolicyMaybeChanged() }
        }
        dspSettingsObserver.start()
        Timber.d("OutputRouteController started")
    }

    fun stop() {
        monitor.stop()
        started = false
    }

    private suspend fun onRouteChanged(deviceKey: String) = applyLock.withLock {
        val profile = profiles.resolveActive(deviceKey)
        Timber.i(
            "Applying output profile route=%s key=%s name=%s limiter=%s sr=%s bal=%.2f width=%.2f mono=%s",
            deviceKey,
            profile.deviceKey,
            profile.displayName,
            profile.limiterOn,
            profile.sampleRateOverride,
            profile.balance,
            profile.width,
            profile.mono,
        )
        playback.reapplyDsp()
        rebuild(dspBuilder.sampleRatePolicyHz(profile))
    }

    private suspend fun onSampleRatePolicyMaybeChanged() = applyLock.withLock {
        val profile = profiles.resolveActive(monitor.deviceKey.value)
        val hz = dspBuilder.sampleRatePolicyHz(profile)
        if (hasAppliedRate && hz == appliedRateHz) return@withLock
        Timber.i("Sample-rate policy changed → %s", hz ?: "match source")
        rebuild(hz)
    }

    private fun rebuild(forcedHz: Int?) {
        val wasPlaying = audioEngine.state.value.isPlaying
        val position = audioEngine.state.value.positionMs
        try {
            audioEngine.rebuildStream(
                sampleRateOverrideHz = forcedHz,
                resumePlaying = wasPlaying,
                resumePositionMs = position,
            )
        } catch (t: Throwable) {
            Timber.e(t, "rebuildStream failed")
        }
        // Recorded even on failure: otherwise every later settings write (the policy combine
        // fires on any write) would retry the rebuild. The next route change retries anyway.
        appliedRateHz = forcedHz
        hasAppliedRate = true
    }
}
