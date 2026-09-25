package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * §8.7/§11 speed-trainer run state owner. Holds the in-flight [SpeedTrainer.State]
 * and the song it was started on, publishes the [SpeedTrainerSnapshot] (run +
 * settings defaults), and advances passes. Playback consequences of a pass
 * (practice speed change, DSP, pause on finish) stay with the controller.
 */
class SpeedTrainerCoordinator(
    private val settings: SettingsRepository,
    scope: CoroutineScope,
) {
    private val _snapshot = MutableStateFlow(SpeedTrainerSnapshot())
    val snapshot: StateFlow<SpeedTrainerSnapshot> = _snapshot.asStateFlow()

    private var run = SpeedTrainer.State()
    private var trainerSongId: Long? = null

    init {
        scope.launch {
            settings.observeValue(SettingsKeys.SPEED_TRAINER_DEFAULTS).collect { raw ->
                val defaults = SpeedTrainer.parseConfig(raw)
                _snapshot.value = _snapshot.value.copy(defaults = defaults)
            }
        }
    }

    val state: SpeedTrainer.State get() = run
    val running: Boolean get() = run.running
    val currentPct: Int get() = run.currentPct

    /** Begin a run on [songId] (§8.7). */
    fun start(state: SpeedTrainer.State, songId: Long) {
        run = state
        trainerSongId = songId
        publish()
    }

    fun stop() {
        run = SpeedTrainer.stop(run)
        trainerSongId = null
        publish()
    }

    /** Advance one trainer pass; returns the new run state. */
    fun pass(): SpeedTrainer.State {
        run = SpeedTrainer.onPass(run)
        publish()
        return run
    }

    /** Stop when the trainer outlived its song (song change). */
    fun stopIfSongChanged(songId: Long): Boolean {
        if (run.running && trainerSongId != null && trainerSongId != songId) {
            stop()
            return true
        }
        return false
    }

    private fun publish() {
        _snapshot.value = _snapshot.value.copy(run = run)
    }
}

/** Live speed-trainer run plus the settings defaults (§8.7 / §11). */
data class SpeedTrainerSnapshot(
    val run: SpeedTrainer.State = SpeedTrainer.State(),
    val defaults: SpeedTrainer.Config = SpeedTrainer.Config(),
)