package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.AudioEngine
import dev.trackforge.player.core.settings.DeviceRules
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On audio route change (§8.6 / §12): resolve the [OutputProfile], re-apply DSP
 * (balance / width / mono / limiter / RG preamp offset), and rebuild the Oboe stream
 * at the profile's sample-rate policy while preserving play position.
 */
@Singleton
class OutputRouteController @Inject constructor(
    private val monitor: AudioRouteMonitor,
    private val profiles: OutputProfileStore,
    private val dspBuilder: PlaybackDspBuilder,
    private val audioEngine: AudioEngine,
    private val queueRepository: QueueRepository,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        monitor.start()
        scope.launch {
            // Seed defaults into settings if empty, apply current route once.
            profiles.getProfiles()
            onRouteChanged(monitor.deviceKey.value)
            // StateFlow already distinct; drop the initial emission we just handled.
            monitor.deviceKey
                .drop(1)
                .collect { key -> onRouteChanged(key) }
        }
        Timber.d("OutputRouteController started")
    }

    fun stop() {
        monitor.stop()
        started = false
    }

    private suspend fun onRouteChanged(deviceKey: String) {
        val rules = DeviceRules.parse(settings.observeValue(SettingsKeys.PER_DEVICE_RULES).first())
        val bound = DeviceRules.ruleFor(rules, deviceKey).profileKey
        val profile = if (bound.isNullOrBlank()) {
            profiles.resolve(deviceKey)
        } else {
            profiles.resolve(bound)
        }
        Timber.i(
            "Applying output profile key=%s name=%s limiter=%s sr=%s bal=%.2f width=%.2f mono=%s",
            profile.deviceKey,
            profile.displayName,
            profile.limiterOn,
            profile.sampleRateOverride,
            profile.balance,
            profile.width,
            profile.mono,
        )

        val song = currentSong()
        val config = dspBuilder.build(song, profile)
        audioEngine.configureDsp(config)

        val forcedHz = dspBuilder.sampleRatePolicyHz(profile)
        val wasPlaying = audioEngine.state.value.isPlaying
        val position = audioEngine.state.value.positionMs
        try {
            audioEngine.rebuildStream(
                sampleRateOverrideHz = forcedHz,
                resumePlaying = wasPlaying,
                resumePositionMs = position,
            )
        } catch (t: Throwable) {
            Timber.e(t, "rebuildStream failed on route change")
        }
    }

    private suspend fun currentSong() =
        queueRepository.observeQueueWithSongs().first()
            .firstOrNull {
                it.queueItem.id == queueRepository.observePlaybackState().first().currentQueueItemId
            }?.song
}
