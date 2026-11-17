package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.SleepTimer
import dev.trackforge.player.core.data.output.OutputGainMixer
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §9 R9-20…R9-23 sleep timer: countdown, then either an immediate fade-and-pause or — with
 * finish-current-track — [PlaybackController.stopAfterCurrent]: nothing is pre-opened, the fade
 * runs over the last fade-length of the current item (or what is left of it) and the controller
 * pauses at the item end (or loop-pass / repeat-one cycle end), capped at 10 min past the duration.
 * The fade is the sleep term of [OutputGainMixer], independent of the focus duck.
 */
@Singleton
class SleepTimerController @Inject constructor(
    private val playback: PlaybackController,
    private val gain: OutputGainMixer,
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
            val session = playback.session.value
            if (cfg.finishCurrent && session.isPlaying) {
                finishCurrentThenPause(cfg.fadeSec)
            } else {
                fadeAndPause(cfg.fadeSec)
            }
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
        playback.cancelStopAfterCurrent()
        gain.setSleepFadeDb(0f)
    }

    /**
     * R9-20/R9-21: wait for the controller to pause at the end of the current item, fading over
     * its last [fadeSec] (starting immediately with what is left if less remains).
     */
    private suspend fun finishCurrentThenPause(fadeSec: Int) {
        playback.stopAfterCurrent()
        val fadeMs = fadeSec * 1_000L
        var fadeSpanMs = 0L
        val finished = withTimeoutOrNull(SleepTimer.FINISH_TRACK_CAP_MS) {
            while (true) {
                val s = playback.session.value
                // The controller clears the flag when it pauses at the item end.
                if (!playback.stopAfterCurrent.value) break
                if (!s.isPlaying && !s.playWhenReady) break // user paused meanwhile
                val remaining = (s.durationMs - s.positionMs).coerceAtLeast(0L)
                if (fadeMs > 0L && s.durationMs > 0L && remaining <= fadeMs) {
                    if (fadeSpanMs == 0L) fadeSpanMs = remaining.coerceAtLeast(1L)
                    val t = 1f - remaining.toFloat() / fadeSpanMs
                    gain.setSleepFadeDb(FADE_FLOOR_DB * t.coerceIn(0f, 1f))
                }
                delay(FADE_STEP_MS)
            }
            true
        }
        if (finished == null) {
            // Cap reached while still playing (e.g. a very long track): fade out now.
            playback.cancelStopAfterCurrent()
            fadeAndPause(fadeSec)
            return
        }
        // The user paused during the wait: the timer is done, so finish-track must not stay armed
        // (it would pause the next resume at its item end and keep blocking pre-open/crossfade).
        if (playback.stopAfterCurrent.value) playback.cancelStopAfterCurrent()
        if (playback.session.value.isPlaying) playback.pause()
        gain.setSleepFadeDb(0f)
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
            gain.setSleepFadeDb(FADE_FLOOR_DB * t)
            delay(stepMs)
        }
        playback.pause()
        gain.setSleepFadeDb(0f)
    }

    private companion object {
        const val FADE_FLOOR_DB = -40f
        const val FADE_STEP_MS = 200L
    }
}
