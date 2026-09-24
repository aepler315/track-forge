package dev.trackforge.player.core.data.playback

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.math.pow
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

    /**
     * §3.4: latch the latest transport failure onto [state] instead of logging alone.
     * Latest failure wins; polling and unrelated calls preserve the latch. Cleared only
     * by a successful [prepare] (or [release]). Minor, self-correcting call sites
     * (play/pause/seek, DSP tweaks, telemetry sync) intentionally stay log-only.
     */
    private fun fail(stage: EngineFailureStage, uri: String?, message: String, t: Throwable? = null) {
        Timber.e(t, "Engine failure stage=%s uri=%s: %s", stage, uri, message)
        _state.update {
            it.copy(error = EnginePlaybackError(uri = uri, stage = stage, message = message))
        }
    }

    private fun clearError() {
        _state.update { if (it.error == null) it else it.copy(error = null) }
    }

    override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) {
        stopPoll()
        var fdLaneOpened = false
        withContext(Dispatchers.IO) {
            try {
                NativeEngine.release()
                fdLaneOpened = openPrimary(uri, durationMs, startPositionMs)
                if (!fdLaneOpened) {
                    fail(
                        EngineFailureStage.PREPARE_FALLBACK,
                        uri,
                        "SAF openFileDescriptor returned null — silence clock only",
                    )
                }
            } catch (t: Throwable) {
                fail(EngineFailureStage.PREPARE, uri, t.message ?: t.javaClass.simpleName, t)
                try {
                    NativeEngine.prepare(uri, durationMs, startPositionMs)
                } catch (t2: Throwable) {
                    fail(EngineFailureStage.PREPARE_FALLBACK, uri, t2.message ?: t2.javaClass.simpleName, t2)
                }
            }
        }
        // fdLaneOpened == true only when the FD decode lane opened cleanly; every other
        // path above has latched a PREPARE/PREPARE_FALLBACK error.
        if (fdLaneOpened) clearError()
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
                    try {
                        NativeEngine.prepareNextFd(fd, uri, durationMs, startPositionMs)
                    } catch (t: Throwable) {
                        // Native did not take ownership — close the detached fd.
                        closeDetachedFd(fd)
                        throw t
                    }
                } else {
                    fail(EngineFailureStage.PREPARE_NEXT, uri, "openFileDescriptor returned null")
                }
            } catch (t: Throwable) {
                fail(EngineFailureStage.PREPARE_NEXT, uri, t.message ?: t.javaClass.simpleName, t)
            }
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    override fun beginTransition(crossfadeMs: Long) {
        try {
            NativeEngine.beginTransition(crossfadeMs)
        } catch (t: Throwable) {
            fail(EngineFailureStage.TRANSITION, null, t.message ?: t.javaClass.simpleName, t)
        }
        startPoll()
        syncFromNative(isPlaying = null)
    }

    override fun cancelNext() {
        try {
            NativeEngine.cancelNext()
        } catch (t: Throwable) {
            // A stale next lane would still promote at EOS — audible failure.
            fail(EngineFailureStage.TRANSITION, null, t.message ?: t.javaClass.simpleName, t)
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
            fail(EngineFailureStage.OUTPUT_STREAM, null, t.message ?: t.javaClass.simpleName, t)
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

    override fun setPracticeOverlay(
        channelIso: Int,
        metronomeOn: Boolean,
        bpm: Float,
        timeSigNum: Int,
        timeSigDen: Int,
        downbeatOffsetMs: Long,
        metronomeGain: Float,
        countInBeats: Int,
    ) {
        try {
            NativeEngine.setPracticeOverlay(
                channelIso = channelIso,
                metronomeOn = metronomeOn,
                bpm = bpm,
                timeSigNum = timeSigNum,
                timeSigDen = timeSigDen,
                downbeatOffsetMs = downbeatOffsetMs,
                metronomeGain = metronomeGain,
                countInBeats = countInBeats,
            )
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.setPracticeOverlay failed")
        }
    }

    override fun setLoop(startMs: Long, endMs: Long) {
        try {
            NativeEngine.setLoop(startMs, endMs)
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.setLoop failed")
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    override fun clearLoop() {
        try {
            NativeEngine.clearLoop()
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.clearLoop failed")
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
    }

    private var lastDsp: DspConfig = DspConfig()
    private var duckGainDb: Float = 0f

    override fun configureDsp(config: DspConfig) {
        lastDsp = config
        applyDsp()
    }

    override fun setDuckGainDb(db: Float) {
        duckGainDb = db
        applyDsp()
    }

    private fun applyDsp() {
        val lin = 10f.pow(duckGainDb / 20f).coerceIn(0f, 1f)
        try {
            NativeEngine.configureDsp(lastDsp.copy(masterVolume = lastDsp.masterVolume * lin))
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.configureDsp failed")
        }
    }

    override suspend fun prepareStems(
        lanes: List<StemLaneSpec>,
        durationMs: Long,
        startPositionMs: Long,
        logicalUri: String,
    ) {
        if (lanes.isEmpty()) {
            prepare(logicalUri, durationMs, startPositionMs)
            return
        }
        stopPoll()
        withContext(Dispatchers.IO) {
            try {
                NativeEngine.release()
                val fds = IntArray(lanes.size) { -1 }
                val uris = Array(lanes.size) { i -> lanes[i].uri }
                val durs = LongArray(lanes.size) { i -> lanes[i].durationMs }
                lanes.forEachIndexed { i, lane ->
                    try {
                        val pfd = context.contentResolver.openFileDescriptor(openableUri(lane.uri), "r")
                        if (pfd != null) {
                            fds[i] = pfd.detachFd()
                        } else {
                            Timber.w("prepareStems: openFileDescriptor null for %s", lane.uri)
                        }
                    } catch (t: Throwable) {
                        Timber.e(t, "prepareStems: failed to open %s", lane.uri)
                    }
                }
                NativeEngine.prepareStems(fds, uris, durs, startPositionMs, logicalUri)
            } catch (t: Throwable) {
                fail(EngineFailureStage.STEMS, logicalUri, t.message ?: t.javaClass.simpleName, t)
                try {
                    val first = lanes.first()
                    openPrimary(first.uri, durationMs, startPositionMs)
                } catch (t2: Throwable) {
                    fail(EngineFailureStage.STEMS, logicalUri, t2.message ?: t2.javaClass.simpleName, t2)
                }
            }
        }
        syncFromNative(isPlaying = false)
    }

    override suspend fun prepareIncomingStems(
        lanes: List<StemLaneSpec>,
        durationMs: Long,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean {
        if (lanes.isEmpty()) return false
        val opened = withContext(Dispatchers.IO) {
            try {
                val fds = IntArray(lanes.size) { -1 }
                val uris = Array(lanes.size) { i -> lanes[i].uri }
                val durs = LongArray(lanes.size) { i -> lanes[i].durationMs }
                lanes.forEachIndexed { i, lane ->
                    try {
                        val pfd = context.contentResolver.openFileDescriptor(openableUri(lane.uri), "r")
                        if (pfd != null) {
                            fds[i] = pfd.detachFd()
                        } else {
                            Timber.w("prepareIncomingStems: openFileDescriptor null for %s", lane.uri)
                        }
                    } catch (t: Throwable) {
                        Timber.e(t, "prepareIncomingStems: failed to open %s", lane.uri)
                    }
                }
                NativeEngine.prepareIncomingStems(fds, uris, durs, startPositionMs, logicalUri)
                NativeEngine.incomingStemCount() > 0
            } catch (t: Throwable) {
                fail(EngineFailureStage.STEMS, logicalUri, t.message ?: t.javaClass.simpleName, t)
                false
            }
        }
        syncFromNative(isPlaying = _state.value.isPlaying)
        return opened
    }

    override fun beginVariantSwap(crossfadeMs: Long) {
        try {
            NativeEngine.beginVariantSwap(crossfadeMs)
        } catch (t: Throwable) {
            fail(EngineFailureStage.VARIANT_SWAP, null, t.message ?: t.javaClass.simpleName, t)
        }
        startPoll()
        syncFromNative(isPlaying = null)
    }

    override fun setStemGains(linearGains: FloatArray) {
        try {
            NativeEngine.setStemGains(linearGains)
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.setStemGains failed")
        }
    }

    /** Returns true when the FD decode lane opened; false when only the URI silence clock ran. */
    private fun openPrimary(uri: String, durationMs: Long, startPositionMs: Long): Boolean {
        val openUri = openableUri(uri)
        val pfd = context.contentResolver.openFileDescriptor(openUri, "r")
        if (pfd != null) {
            val fd = pfd.detachFd()
            try {
                // Logical [uri] may carry #cue=N; FD opens the base document.
                // Ownership of [fd] transfers to native (closed on engine Release) — native
                // never throws on its own paths, so this guard only covers link/marshal
                // failures and keeps the detached fd from leaking across a prepare retry.
                NativeEngine.prepareFd(fd, uri, durationMs, startPositionMs)
            } catch (t: Throwable) {
                closeDetachedFd(fd)
                throw t
            }
            return true
        }
        Timber.w("openFileDescriptor returned null for %s — silence clock only", uri)
        NativeEngine.prepare(uri, durationMs, startPositionMs)
        return false
    }

    /** Adopt-and-close for an fd that was detached but never handed to native. */
    private fun closeDetachedFd(fd: Int) {
        try {
            ParcelFileDescriptor.adoptFd(fd).close()
        } catch (t: Throwable) {
            Timber.w(t, "closeDetachedFd failed for fd=%d", fd)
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
                loopWrapCount = NativeEngine.loopWrapCount(),
                error = _state.value.error,
            )
        } catch (t: Throwable) {
            Timber.e(t, "syncFromNative failed")
        }
    }

    private companion object {
        const val POLL_MS = 100L
    }
}
