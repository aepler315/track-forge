package dev.trackforge.player.core.data.playback

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.engine.audio.DspConfig
import dev.trackforge.player.engine.audio.NativeEngine
import dev.trackforge.player.engine.audio.OutputConfig
import dev.trackforge.player.engine.audio.OutputStreamInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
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

    private val _engineRateHz = MutableStateFlow(AudioEngine.DEFAULT_ENGINE_RATE_HZ)
    override val engineRateHz: StateFlow<Int> = _engineRateHz.asStateFlow()

    // --- §8.3b transport events (BN-232) ---------------------------------------------------
    /** The one transport thread that drains the engine's event ring (R8.3b-01). */
    private val transportDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tf-transport").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val _events = MutableSharedFlow<TransportEvent>(extraBufferCapacity = 256)
    override val transportEvents: Flow<TransportEvent> = _events.asSharedFlow()

    // A lambda, not NativeEngine::drainEvents: the reference would load the library at construction.
    private val pump = TransportEventPump({ buf -> NativeEngine.drainEvents(buf) }) { event ->
        // State first, so a collector that reads [state] on the event sees what the event says.
        if (event.type == TransportEvent.Type.TrackBoundary || event.type == TransportEvent.Type.EndOfStream ||
            event.type == TransportEvent.Type.DecodeError
        ) {
            syncFromNative(isPlaying = null)
        }
        _events.emit(event)
    }

    override fun currentItemToken(): Long = try {
        NativeEngine.currentItemToken()
    } catch (t: Throwable) {
        0L
    }

    /** Reads the negotiated stream rate (control thread; the audio callback never takes this path). */
    private fun refreshEngineRate() {
        val reported = try {
            NativeEngine.outputInfo().sampleRate
        } catch (t: Throwable) {
            Timber.e(t, "outputInfo failed")
            0
        }
        _engineRateHz.update { AudioEngine.nextEngineRate(it, reported) }
    }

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

    override fun rejectPreparation(uri: String, message: String) {
        release()
        fail(EngineFailureStage.PREPARE, uri, message)
    }

    override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) {
        stopPoll()
        withContext(Dispatchers.IO) {
            try {
                NativeEngine.release()
                coroutineContext.ensureActive()
                check(openPrimary(uri, durationMs, startPositionMs)) { "Audio could not be opened or decoded" }
                coroutineContext.ensureActive()
                clearError()
            } catch (cancelled: CancellationException) {
                NativeEngine.release()
                throw cancelled
            } catch (t: Throwable) {
                fail(EngineFailureStage.PREPARE, uri, "Audio could not be opened or decoded", t)
            }
        }
        syncFromNative(isPlaying = false)
    }

    override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) {
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openFileDescriptor(openableUri(uri), "r").use { pfd ->
                    check(pfd != null) { "Audio document is unavailable" }
                    coroutineContext.ensureActive()
                    check(NativeEngine.prepareNextFd(pfd.fd, uri, durationMs, startPositionMs)) { "Incoming audio could not be decoded" }
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (t: Throwable) {
                fail(EngineFailureStage.PREPARE_NEXT, uri, "Incoming audio could not be opened or decoded", t)
            }
        }
        syncFromNative(isPlaying = null)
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

    override fun promoteNextNow(): Boolean {
        val promoted = try {
            NativeEngine.promoteNextNow()
        } catch (t: Throwable) {
            fail(EngineFailureStage.TRANSITION, null, t.message ?: t.javaClass.simpleName, t)
            false
        }
        if (promoted) startPoll()
        syncFromNative(isPlaying = null)
        return promoted
    }

    override fun configureOutput(config: OutputConfig) {
        try {
            NativeEngine.configureOutput(config)
        } catch (t: Throwable) {
            fail(EngineFailureStage.OUTPUT_STREAM, null, t.message ?: t.javaClass.simpleName, t)
        }
        refreshEngineRate()
    }

    override fun outputInfo(): OutputStreamInfo = try {
        NativeEngine.outputInfo()
    } catch (t: Throwable) {
        Timber.e(t, "outputInfo failed")
        OutputStreamInfo()
    }

    override fun setSpectrumEnabled(enabled: Boolean) {
        try {
            NativeEngine.setSpectrumEnabled(enabled)
        } catch (t: Throwable) {
            Timber.e(t, "setSpectrumEnabled failed")
        }
    }

    override fun readSpectrum(out: FloatArray, minHz: Float, maxHz: Float): Boolean = try {
        NativeEngine.readSpectrum(out, minHz, maxHz)
    } catch (t: Throwable) {
        Timber.e(t, "readSpectrum failed")
        false
    }

    override fun takeRouteLost(): Boolean = try {
        NativeEngine.takeRouteLost()
    } catch (t: Throwable) {
        Timber.e(t, "takeRouteLost failed")
        false
    }

    override fun setWindowEnd(endMs: Long) {
        try {
            NativeEngine.setWindowEnd(endMs)
        } catch (t: Throwable) {
            Timber.e(t, "setWindowEnd failed")
        }
    }

    override fun setNextWindowEnd(endMs: Long) {
        try {
            NativeEngine.setNextWindowEnd(endMs)
        } catch (t: Throwable) {
            Timber.e(t, "setNextWindowEnd failed")
        }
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
        syncFromNative(isPlaying = null)
        if (resumePlaying) startPoll()
    }

    override fun play() {
        if (_state.value.preparedUri == null && NativeEngine.preparedUri().isEmpty()) return
        try {
            NativeEngine.play()
        } catch (t: Throwable) {
            fail(EngineFailureStage.OUTPUT_STREAM, _state.value.preparedUri, "Audio output could not start", t)
            return
        }
        syncFromNative(isPlaying = null)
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

    override fun configureNextDsp(config: DspConfig) {
        try {
            NativeEngine.configureNextDsp(config)
        } catch (t: Throwable) {
            Timber.e(t, "NativeEngine.configureNextDsp failed")
        }
    }

    override fun beginStemTransition(crossfadeMs: Long) {
        try {
            NativeEngine.beginStemTransition(crossfadeMs)
        } catch (t: Throwable) {
            fail(EngineFailureStage.TRANSITION, null, t.message ?: t.javaClass.simpleName, t)
        }
        startPoll()
        syncFromNative(isPlaying = null)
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

    override suspend fun prepareStems(lanes: List<StemLaneSpec>, durationMs: Long, startPositionMs: Long, logicalUri: String) {
        stopPoll()
        withContext(Dispatchers.IO) {
            try {
                NativeEngine.release()
                check(withStemDescriptors(lanes) { fds ->
                    NativeEngine.prepareStems(fds, lanes.map { it.uri }.toTypedArray(), lanes.map { it.durationMs }.toLongArray(), startPositionMs, logicalUri)
                }) { "Every stem must open and decode successfully" }
                clearError()
            } catch (cancelled: CancellationException) { NativeEngine.release(); throw cancelled
            } catch (t: Throwable) { fail(EngineFailureStage.STEMS, logicalUri, "Stem set could not be opened or decoded", t) }
        }
        syncFromNative(isPlaying = false)
    }

    override suspend fun prepareIncomingStems(lanes: List<StemLaneSpec>, durationMs: Long, startPositionMs: Long, logicalUri: String): Boolean {
        val opened = withContext(Dispatchers.IO) {
            try {
                check(withStemDescriptors(lanes) { fds ->
                    NativeEngine.prepareIncomingStems(fds, lanes.map { it.uri }.toTypedArray(), lanes.map { it.durationMs }.toLongArray(), startPositionMs, logicalUri)
                }) { "Every incoming stem must decode successfully" }
                true
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (t: Throwable) { fail(EngineFailureStage.STEMS, logicalUri, "Incoming stem set could not be opened or decoded", t); false }
        }
        syncFromNative(isPlaying = null)
        return opened
    }

    private suspend fun withStemDescriptors(lanes: List<StemLaneSpec>, handoff: (IntArray) -> Boolean): Boolean {
        require(lanes.isNotEmpty()) { "Stem set is empty" }
        val opened = mutableListOf<ParcelFileDescriptor>()
        try {
            for (lane in lanes) {
                coroutineContext.ensureActive()
                opened += checkNotNull(context.contentResolver.openFileDescriptor(openableUri(lane.uri), "r"))
            }
            coroutineContext.ensureActive()
            return handoff(opened.map { it.fd }.toIntArray())
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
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

    private fun openPrimary(uri: String, durationMs: Long, startPositionMs: Long): Boolean =
        context.contentResolver.openFileDescriptor(openableUri(uri), "r").use { pfd ->
            pfd != null && NativeEngine.prepareFd(pfd.fd, uri, durationMs, startPositionMs)
        }

    /** SAF open ignores/rejects fragment; cue children use `docUri#cue=N`. */
    private fun openableUri(uri: String): Uri {
        val base = uri.substringBefore('#')
        return Uri.parse(base)
    }

    /**
     * While playing, the transport thread drains engine events every [DRAIN_MS] and syncs the
     * polled state every [POLL_MS]. Nothing runs while paused or idle (R8.3-07). An end of
     * stream is posted before the ended flag, so the final drain after the loop sees it.
     */
    private fun startPoll() {
        stopPoll()
        pollJob = scope.launch(transportDispatcher) {
            var sinceSync = POLL_MS
            while (isActive) {
                pump.pumpOnce()
                if (sinceSync >= POLL_MS) {
                    syncFromNative(isPlaying = null)
                    sinceSync = 0L
                    val s = _state.value
                    if (!s.isPlaying && !s.transitionComplete && (s.ended || s.preparedUri == null)) {
                        pump.pumpOnce()
                        break
                    }
                }
                delay(DRAIN_MS)
                sinceSync += DRAIN_MS
            }
        }
    }

    private fun stopPoll() {
        val job = pollJob ?: return
        job.cancel()
        pollJob = null
        // Deliver what the engine raised before the stop, still on the transport thread, in order.
        scope.launch(transportDispatcher) { pump.pumpOnce() }
    }

    private fun syncFromNative(isPlaying: Boolean?) {
        try {
            val failure = NativeEngine.failureCode()
            if (failure != 0 && _state.value.error == null) fail(
                when (failure) { 3 -> EngineFailureStage.OUTPUT_STREAM; 4 -> EngineFailureStage.PREPARE_NEXT; else -> EngineFailureStage.PREPARE },
                _state.value.preparedUri,
                if (failure == 3) "Audio output could not start" else "Audio decoding failed",
            )
            val playing = isPlaying ?: NativeEngine.isPlaying()
            val transition = NativeEngine.transitionComplete()
            val ended = NativeEngine.isEnded() && !transition
            val pos = NativeEngine.positionMs()
            val dur = NativeEngine.durationMs()
            val prepared = NativeEngine.preparedUri().ifEmpty { null }
            val hasNext = NativeEngine.hasNextPrepared()
            val next = NativeEngine.nextUri().ifEmpty { null }
            _state.value = EnginePlaybackState(
                isPlaying = playing && !ended && failure !in 1..3,
                isBuffering = NativeEngine.isBuffering(),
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
            // Prepare, transitions, rebuilds (route/rate changes) and the play poll all land here.
            _engineRateHz.update { AudioEngine.nextEngineRate(it, NativeEngine.outputInfo().sampleRate) }
        } catch (t: Throwable) {
            Timber.e(t, "syncFromNative failed")
        }
    }

    private companion object {
        const val POLL_MS = 100L
        const val DRAIN_MS = 20L
    }
}
