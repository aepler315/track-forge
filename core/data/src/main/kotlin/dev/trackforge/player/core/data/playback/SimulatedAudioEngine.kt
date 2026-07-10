package dev.trackforge.player.core.data.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * M1 stand-in for the native engine: advances [positionMs] on a wall-clock ticker so queue
 * advance, seek bars, Media3 session state, and practice markers can be wired before FFmpeg
 * decode exists. Produces no audio. Build note: replace the Hilt binding with a native
 * implementation that opens the same URI via fd/AVIOContext when §8.2 lands.
 */
@Singleton
class SimulatedAudioEngine @Inject constructor(
    @ApplicationScope private val scope: CoroutineScope,
) : AudioEngine {

    private val _state = MutableStateFlow(EnginePlaybackState())
    override val state: StateFlow<EnginePlaybackState> = _state.asStateFlow()

    private var tickJob: Job? = null

    override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) {
        stopTicker()
        val clamped = startPositionMs.coerceIn(0L, max(0L, durationMs))
        _state.value = EnginePlaybackState(
            isPlaying = false,
            positionMs = clamped,
            durationMs = max(0L, durationMs),
            preparedUri = uri,
            ended = false,
        )
    }

    override fun play() {
        val current = _state.value
        if (current.preparedUri == null) return
        if (current.ended || (current.durationMs > 0 && current.positionMs >= current.durationMs)) {
            _state.update { it.copy(positionMs = 0L, ended = false) }
        }
        _state.update { it.copy(isPlaying = true, ended = false) }
        startTicker()
    }

    override fun pause() {
        stopTicker()
        _state.update { it.copy(isPlaying = false) }
    }

    override fun seekTo(positionMs: Long) {
        val duration = _state.value.durationMs
        val clamped = positionMs.coerceIn(0L, max(0L, duration))
        _state.update {
            it.copy(
                positionMs = clamped,
                ended = duration > 0 && clamped >= duration,
            )
        }
    }

    override fun release() {
        stopTicker()
        _state.value = EnginePlaybackState()
    }

    private fun startTicker() {
        stopTicker()
        tickJob = scope.launch {
            // Fixed-step advancement (not wall-clock) so unit tests under a virtual dispatcher
            // can drive position with advanceTimeBy, and so load spikes don't skip the stub.
            while (isActive && _state.value.isPlaying) {
                delay(TICK_MS)
                val snapshot = _state.value
                if (!snapshot.isPlaying) break
                val next = min(snapshot.positionMs + TICK_MS, snapshot.durationMs)
                val ended = snapshot.durationMs > 0 && next >= snapshot.durationMs
                _state.update {
                    it.copy(
                        positionMs = next,
                        isPlaying = !ended,
                        ended = ended,
                    )
                }
                if (ended) break
            }
        }
    }

    private fun stopTicker() {
        tickJob?.cancel()
        tickJob = null
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
