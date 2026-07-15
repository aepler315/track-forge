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
 * Unit-test stand-in for the native engine: advances [positionMs] on a fixed-step ticker so
 * queue advance, seek bars, Media3 session state, and practice markers can be driven under a
 * virtual dispatcher. Produces no audio. Production Hilt binding is [NativeAudioEngine].
 */
@Singleton
class SimulatedAudioEngine @Inject constructor(
    @ApplicationScope private val scope: CoroutineScope,
) : AudioEngine {

    private val _state = MutableStateFlow(EnginePlaybackState())
    override val state: StateFlow<EnginePlaybackState> = _state.asStateFlow()

    private var tickJob: Job? = null
    private var pendingNextUri: String? = null
    private var pendingNextDurationMs: Long = 0L
    private var armedCrossfadeMs: Long = -1L

    override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) {
        stopTicker()
        pendingNextUri = null
        armedCrossfadeMs = -1L
        val clamped = startPositionMs.coerceIn(0L, max(0L, durationMs))
        _state.value = EnginePlaybackState(
            isPlaying = false,
            positionMs = clamped,
            durationMs = max(0L, durationMs),
            preparedUri = uri,
            ended = false,
            hasNextPrepared = false,
            nextUri = null,
            transitionComplete = false,
        )
    }

    override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) {
        pendingNextUri = uri
        pendingNextDurationMs = max(0L, durationMs)
        _state.update {
            it.copy(hasNextPrepared = true, nextUri = uri, transitionComplete = false)
        }
    }

    override fun beginTransition(crossfadeMs: Long) {
        if (pendingNextUri == null) return
        armedCrossfadeMs = crossfadeMs.coerceAtLeast(0L)
        // For crossfade > 0, promote immediately after "fade" (simulated as instant promote).
        // For 0, promote on natural end in the ticker.
        if (armedCrossfadeMs > 0L) {
            promoteNext()
        }
    }

    override fun cancelNext() {
        pendingNextUri = null
        armedCrossfadeMs = -1L
        _state.update {
            it.copy(hasNextPrepared = false, nextUri = null)
        }
    }

    override fun clearTransitionComplete() {
        _state.update { it.copy(transitionComplete = false) }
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
                val atEnd = snapshot.durationMs > 0 && next >= snapshot.durationMs
                if (atEnd && pendingNextUri != null && armedCrossfadeMs == 0L) {
                    promoteNext()
                    continue
                }
                val ended = atEnd && pendingNextUri == null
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

    private fun promoteNext() {
        val uri = pendingNextUri ?: return
        val dur = pendingNextDurationMs
        pendingNextUri = null
        armedCrossfadeMs = -1L
        _state.value = EnginePlaybackState(
            isPlaying = true,
            positionMs = 0L,
            durationMs = dur,
            preparedUri = uri,
            ended = false,
            hasNextPrepared = false,
            nextUri = null,
            transitionComplete = true,
        )
        startTicker()
    }

    private fun stopTicker() {
        tickJob?.cancel()
        tickJob = null
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
