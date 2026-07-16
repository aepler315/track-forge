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
 * Production [AudioEngine]: SAF FD → native Oboe + dual decode lanes (gapless/crossfade)
 * + DSP bus. Polls transport state for Compose/Media3 observers.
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
                openPrimary(uri, durationMs, startPositionMs)
            } catch (t: Throwable) {
                Timber.e(t, "Native prepare failed for %s — falling back to URI-only silence", uri)
                try {
                    NativeEngine.prepare(uri, durationMs, startPositionMs)
                } catch (t2: Throwable) {
                    Timber.e(t2, "URI-only prepare also failed")
                }
            }
        }
        syncFromNative(isPlaying = false)
    }

    override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) {
        withContext(Dispatchers.IO) {
            try {
                val openUri = openableUri(uri)
                val pfd = context.contentResolver.openFileDescriptor(openUri, "r")
                if (pfd != null) {
                    val fd = pfd.detachFd()
                    // Keep logical [uri] (may include #cue=N) for host identity matching.
                    NativeEngine.prepareNextFd(fd, uri, durationMs, startPositionMs)
                } else {
                    Timber.w("prepareNext: openFileDescriptor null for %s", uri)
                }
            } catch (t: Throwable) {
                Timber.e(t, "prepareNext failed for %s", uri)
            }
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    override fun beginTransition(crossfadeMs: Long) {
        try {
            NativeEngine.beginTransition(crossfadeMs)
        } catch (t: Throwable) {
            Timber.e(t, "beginTransition failed")
        }
        startPoll()
        syncFromNative(isPlaying = null)
    }

    override fun cancelNext() {
        try {
            NativeEngine.cancelNext()
        } catch (t: Throwable) {
            Timber.e(t, "cancelNext failed")
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    override fun clearTransitionComplete() {
        try {
            NativeEngine.clearTransitionComplete()
        } catch (t: Throwable) {
            Timber.e(t, "clearTransitionComplete failed")
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    override fun rebuildStream(
        sampleRateOverrideHz: Int?,
        resumePlaying: Boolean,
        resumePositionMs: Long,
    ) {
        try {
            NativeEngine.rebuildStream(
                sampleRateOverrideHz = sampleRateOverrideHz ?: 0,
                resumePlaying = resumePlaying,
                resumePositionMs = resumePositionMs,
            )
        } catch (t: Throwable) {
            Timber.e(t, "rebuildStream failed")
        }
        syncFromNative(isPlaying = if (resumePlaying) true else null)
        if (resumePlaying) startPoll()
    }

    override fun play() {
        if (_state.value.preparedUri == null && NativeEngine.preparedUri().isEmpty()) return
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

    private fun openPrimary(uri: String, durationMs: Long, startPositionMs: Long) {
        val openUri = openableUri(uri)
        val pfd = context.contentResolver.openFileDescriptor(openUri, "r")
        if (pfd != null) {
            val fd = pfd.detachFd()
            // Logical [uri] may carry #cue=N; FD opens the base document.
            NativeEngine.prepareFd(fd, uri, durationMs, startPositionMs)
        } else {
            Timber.w("openFileDescriptor returned null for %s — silence clock only", uri)
            NativeEngine.prepare(uri, durationMs, startPositionMs)
        }
    }

    /** SAF open ignores/rejects fragment; cue children use `docUri#cue=N`. */
    private fun openableUri(uri: String): Uri {
        val base = uri.substringBefore('#')
        return Uri.parse(base)
    }

    private fun startPoll() {
        stopPoll()
        pollJob = scope.launch {
            while (isActive) {
                syncFromNative(isPlaying = null)
                val s = _state.value
                if (!s.isPlaying && !s.transitionComplete && (s.ended || s.preparedUri == null)) break
                delay(POLL_MS)
            }
        }
    }

    private fun stopPoll() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun syncFromNative(isPlaying: Boolean?) {
        try {
            val playing = isPlaying ?: NativeEngine.isPlaying()
            val transition = NativeEngine.transitionComplete()
            val ended = NativeEngine.isEnded() && !transition
            val pos = NativeEngine.positionMs()
            val dur = NativeEngine.durationMs().takeIf { it > 0 } ?: _state.value.durationMs
            val prepared = NativeEngine.preparedUri().ifEmpty { _state.value.preparedUri }
            val hasNext = NativeEngine.hasNextPrepared()
            val next = NativeEngine.nextUri().ifEmpty { null }
            _state.value = EnginePlaybackState(
                isPlaying = playing && !ended,
                positionMs = pos,
                durationMs = dur,
                preparedUri = prepared,
                ended = ended,
                hasNextPrepared = hasNext,
                nextUri = next,
                transitionComplete = transition,
            )
        } catch (t: Throwable) {
            Timber.e(t, "syncFromNative failed")
        }
    }

    private companion object {
        const val POLL_MS = 100L
    }
}
