package dev.trackforge.player.core.data.playback

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.engine.audio.DspConfig
import dev.trackforge.player.engine.audio.NativeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Production [AudioEngine]: opens the SAF document as a seekable FD, hands it to the
 * native Oboe + decode lane (WAV interim / FFmpeg when vendored), and polls transport
 * state for Compose/Media3 observers.
 *
 * Unit tests keep using [SimulatedAudioEngine] (manual construction). Hilt binds this
 * implementation for the running app.
 */
@Singleton
class NativeAudioEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
) : AudioEngine {

    private val _state = MutableStateFlow(EnginePlaybackState())
    override val state: StateFlow<EnginePlaybackState> = _state.asStateFlow()

    private var pollJob: Job? = null

    override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) {
        stopPoll()
        withContext(Dispatchers.IO) {
            try {
                NativeEngine.release()
                val parsed = Uri.parse(uri)
                val pfd = context.contentResolver.openFileDescriptor(parsed, "r")
                if (pfd != null) {
                    // detachFd transfers ownership to native; do not close the PFD after.
                    val fd = pfd.detachFd()
                    NativeEngine.prepareFd(fd, uri, durationMs, startPositionMs)
                } else {
                    Timber.w("openFileDescriptor returned null for %s — silence clock only", uri)
                    NativeEngine.prepare(uri, durationMs, startPositionMs)
                }
            } catch (t: Throwable) {
                Timber.e(t, "Native prepare failed for %s — falling back to URI-only silence", uri)
                try {
                    NativeEngine.prepare(uri, durationMs, startPositionMs)
                } catch (t2: Throwable) {
                    Timber.e(t2, "URI-only prepare also failed")
                }
            }
        }
        // Prefer tag duration; native may have discovered a better value from the file (WAV).
        val resolvedDuration = try {
            NativeEngine.durationMs().takeIf { it > 0 } ?: durationMs.coerceAtLeast(0L)
        } catch (_: Throwable) {
            durationMs.coerceAtLeast(0L)
        }
        val resolvedPos = try {
            NativeEngine.positionMs().coerceAtLeast(0L)
        } catch (_: Throwable) {
            startPositionMs.coerceAtLeast(0L)
        }
        _state.value = EnginePlaybackState(
            isPlaying = false,
            positionMs = resolvedPos,
            durationMs = resolvedDuration,
            preparedUri = uri,
            ended = false,
        )
    }

    override fun play() {
        if (_state.value.preparedUri == null) return
        try {
            NativeEngine.play()
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.play failed")
            return
        }
        _state.value = _state.value.copy(isPlaying = true, ended = false)
        startPoll()
    }

    override fun pause() {
        try {
            NativeEngine.pause()
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.pause failed")
        }
        stopPoll()
        syncFromNative(isPlaying = false)
    }

    override fun seekTo(positionMs: Long) {
        try {
            NativeEngine.seekTo(positionMs)
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.seekTo failed")
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    override fun release() {
        stopPoll()
        try {
            NativeEngine.release()
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.release failed")
        }
        _state.value = EnginePlaybackState()
    }

    override fun configureDsp(config: DspConfig) {
        try {
            NativeEngine.configureDsp(config)
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.configureDsp failed")
        }
    }

    private fun startPoll() {
        stopPoll()
        pollJob = scope.launch {
            while (isActive) {
                syncFromNative(isPlaying = null)
                if (_state.value.ended || !_state.value.isPlaying) break
                delay(POLL_MS)
            }
        }
    }

    private fun stopPoll() {
        pollJob?.cancel()
        pollJob = null
    }

    /**
     * @param isPlaying force play flag; null = read from native
     */
    private fun syncFromNative(isPlaying: Boolean?) {
        try {
            val playing = isPlaying ?: NativeEngine.isPlaying()
            val ended = NativeEngine.isEnded()
            val pos = NativeEngine.positionMs()
            val dur = NativeEngine.durationMs().takeIf { it > 0 }
                ?: _state.value.durationMs
            _state.value = _state.value.copy(
                isPlaying = playing && !ended,
                positionMs = pos,
                durationMs = dur,
                ended = ended,
            )
        } catch (t: Throwable) {
            Timber.e(t, "syncFromNative failed")
        }
    }

    private companion object {
        const val POLL_MS = 200L
    }
}
