package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.SleepTimer
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §9 sleep timer: countdown, optional wait-for-end-of-track, equal-power-style fade via duck, then pause.
 */
@Singleton
class SleepTimerController @Inject constructor(
    private val playback: PlaybackController,
    private val audioEngine: AudioEngine,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _remainingMs = MutableStateFlow(0L)
    val remainingMs: StateFlow<Long> = _remainingMs.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private var job: Job? = null

    fun toggle() {
        if (_running.value) cancel() else start()
    }

    fun start(config: SleepTimer.Config? = null) {
        begin { config ?: storedDefaults() }
    }

    /** Start with [durationMin], keeping stored fade / finish-current defaults. */
    fun start(durationMin: Int) {
        begin { storedDefaults().copy(durationMin = durationMin) }
    }

    fun cancel() {
        stopJob()
        _running.value = false
        _remainingMs.value = 0L
    }

    private fun begin(resolve: suspend () -> SleepTimer.Config) {
        stopJob()
        job = scope.launch {
            val cfg = resolve().clamp()
            _running.value = true
            var left = cfg.durationMin * 60_000L
            _remainingMs.value = left
            while (left > 0L) {
                val step = minOf(1_000L, left)
                delay(step)
                left -= step
                _remainingMs.value = left
            }
            if (cfg.finishCurrent && playback.session.value.isPlaying) {
                val songId = playback.session.value.currentSong?.id
                playback.session
                    .map { it.currentSong?.id to it.isPlaying }
                    .distinctUntilChanged()
                    .first { (id, playing) -> id != songId || !playing }
            }
            fadeAndPause(cfg.fadeSec)
            _running.value = false
            _remainingMs.value = 0L
            job = null
        }
    }

    private suspend fun storedDefaults(): SleepTimer.Config =
        SleepTimer.parseConfig(settings.observeValue(SettingsKeys.SLEEP_TIMER_DEFAULTS).first())

    private fun stopJob() {
        job?.cancel()
        job = null
        audioEngine.setDuckGainDb(0f)
    }

    private suspend fun fadeAndPause(fadeSec: Int) {
        if (fadeSec <= 0) {
            playback.pause()
            return
        }
        val steps = (fadeSec * 5).coerceAtLeast(1)
        val stepMs = (fadeSec * 1000L) / steps
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            audioEngine.setDuckGainDb(-40f * t)
            delay(stepMs)
        }
        playback.pause()
        audioEngine.setDuckGainDb(0f)
    }
}
