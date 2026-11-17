package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.Metronome
import dev.trackforge.player.engine.audio.DspConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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

    // §8.3b transport events, raised where the native engine raises them (BN-232).
    private val _events = MutableSharedFlow<TransportEvent>(extraBufferCapacity = 256)
    override val transportEvents: Flow<TransportEvent> = _events.asSharedFlow()
    private var tokenCounter = 0L
    private var currentToken = 0L
    private var nextToken = 0L
    private var eventSeq = 0L

    /** Every event emitted, in order — test inspection only. */
    val emittedEvents: MutableList<TransportEvent> = mutableListOf()

    /**
     * Clock of [TransportEvent.presentationNanos] (tests point it at virtual time) and the
     * simulated output latency between the engine frame and its presentation (§8.3a).
     */
    var nanoClock: () -> Long = { System.nanoTime() }
    var outputLatencyMs: Long = 0L

    /**
     * Mid-track decode errors (§8.3b R8.3b-05, tests only): uri → source ms at which its decode
     * fails. Like the native engine: a pre-opened next item is cut to at once (DecodeError
     * advanced, then TrackBoundary); otherwise playback stops with the error latched and a
     * DecodeError for the host to act on.
     */
    var midTrackFailures: Map<String, Long> = emptyMap()

    override fun currentItemToken(): Long = currentToken

    override fun monotonicNanos(): Long = nanoClock()

    private fun emit(type: TransportEvent.Type, token: Long, arg0: Long = 0L, arg1: Long = 0L, arg2: Long = 0L) {
        val event = TransportEvent(
            type = type,
            seq = ++eventSeq,
            presentationNanos = nanoClock() + outputLatencyMs * 1_000_000L,
            itemToken = token,
            arg0 = arg0,
            arg1 = arg1,
            arg2 = arg2,
        )
        emittedEvents += event
        _events.tryEmit(event)
    }

    private var tickJob: Job? = null
    private var pendingNextUri: String? = null
    private var pendingNextDurationMs: Long = 0L
    private var pendingNextStartMs: Long = 0L
    private var pendingIncomingStems: List<String> = emptyList()
    private var pendingIncomingDurationMs: Long = 0L
    private var pendingIncomingStartMs: Long = 0L
    private var pendingIncomingLogicalUri: String? = null
    private var armedCrossfadeMs: Long = -1L

    /** Count of next-lane promotions (gapless/crossfade) — test inspection only. */
    var promotions: Int = 0
        private set

    /**
     * Tests only: at a natural end, deliver EndOfStream while [state] still shows ended = false
     * (playing already false) and raise the ended flag this long afterwards. The native engine
     * posts the event just before it stores the flag, so its drain can sync state in between.
     */
    var endedFlagLagMs: Long = 0L

    /** Count of natural ends latched by the ticker (no promotion) — test inspection only. */
    var endedCount: Int = 0
        private set

    /** Last stem URIs prepared via [prepareStems] — test inspection only. */
    var lastStemUris: List<String> = emptyList()
        private set

    /** Last linear gains pushed via [setStemGains] — test inspection only. */
    var lastStemGains: FloatArray = floatArrayOf()
        private set

    var lastChannelIso: Int = 0
        private set
    var lastMetronomeOn: Boolean = false
        private set
    var lastBpm: Float = 120f
        private set
    var lastDsp: DspConfig? = null
        private set
    /** Last [configureNextDsp] (§8.1 next-song front end), for tests. */
    var lastNextDsp: DspConfig? = null
        private set
    /** [lastDsp] as it stood when the last crossfade began (the current graph must still be A's). */
    var dspAtLastCrossfade: DspConfig? = null
        private set
    private var pendingCountInBeats: Int = 0
    /** Count-in beats of the last [setPracticeOverlay], for tests (R11-20, BN-211). */
    var lastCountInBeats: Int = 0
        private set
    private var loopStartMs: Long = 0L
    private var loopEndMs: Long = 0L
    private var loopOn: Boolean = false
    var lastLoopStartMs: Long = -1L
        private set
    var lastLoopEndMs: Long = -1L
        private set

    /**
     * URIs whose audio "cannot be opened or decoded" (§8.3b decode error injection, tests only).
     * [prepare] then latches a PREPARE error with nothing prepared, as [NativeAudioEngine] does;
     * [prepareNext] leaves the next lane unarmed (the primary ends naturally) and latches a
     * PREPARE_NEXT error while the primary keeps playing, as [NativeAudioEngine] does.
     */
    var failingUris: Set<String> = emptySet()

    /** Every URI passed to [prepare], in order — test inspection only. */
    val preparedUris: MutableList<String> = mutableListOf()

    override suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long) {
        stopTicker()
        preparedUris += uri
        if (uri in failingUris) {
            pendingNextUri = null
            armedCrossfadeMs = -1L
            currentToken = 0L
            nextToken = 0L
            _state.value = EnginePlaybackState(
                error = EnginePlaybackError(uri, EngineFailureStage.PREPARE, "Audio could not be opened or decoded"),
            )
            return
        }
        pendingNextUri = null
        pendingIncomingStems = emptyList()
        pendingIncomingLogicalUri = null
        armedCrossfadeMs = -1L
        lastStemUris = emptyList()
        loopOn = false
        lastLoopStartMs = -1L
        lastLoopEndMs = -1L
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
        currentToken = ++tokenCounter
        nextToken = 0L
        emit(TransportEvent.Type.Discontinuity, currentToken, arg0 = clamped)
    }

    override suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long) {
        if (uri in failingUris) {
            _state.update {
                it.copy(error = EnginePlaybackError(uri, EngineFailureStage.PREPARE_NEXT, "Incoming audio could not be opened or decoded"))
            }
            return
        }
        pendingNextUri = uri
        nextToken = ++tokenCounter
        pendingNextDurationMs = max(0L, durationMs)
        pendingNextStartMs = startPositionMs.coerceAtLeast(0L)
        pendingIncomingStems = emptyList()
        pendingIncomingLogicalUri = null
        _state.update {
            it.copy(hasNextPrepared = true, nextUri = uri, transitionComplete = false)
        }
    }

    override fun beginTransition(crossfadeMs: Long) {
        if (pendingNextUri == null) return
        armedCrossfadeMs = crossfadeMs.coerceAtLeast(0L)
        if (armedCrossfadeMs > 0L) dspAtLastCrossfade = lastDsp
        // For crossfade > 0, promote immediately after "fade" (simulated as instant promote).
        // For 0, mirror native BeginTransition(0): arm only, promote when the primary drains —
        // or right now when it already has (armed after EOS).
        val snapshot = _state.value
        val drained = snapshot.ended ||
            (snapshot.durationMs > 0 && snapshot.positionMs >= snapshot.durationMs)
        if (armedCrossfadeMs > 0L || drained) {
            promoteNext()
        }
    }

    override fun cancelNext() {
        nextToken = 0L
        pendingNextUri = null
        pendingNextStartMs = 0L
        pendingIncomingStems = emptyList()
        pendingIncomingLogicalUri = null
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
        val countIn = pendingCountInBeats
        pendingCountInBeats = 0
        if (countIn > 0) {
            val waitMs = (Metronome.grid(lastBpm).beatMs * countIn).toLong()
            scope.launch {
                delay(waitMs)
                if (_state.value.isPlaying) startTicker()
            }
            return
        }
        startTicker()
    }

    override fun setLoop(startMs: Long, endMs: Long) {
        if (endMs <= startMs) {
            clearLoop()
            return
        }
        loopStartMs = startMs.coerceAtLeast(0L)
        loopEndMs = endMs
        loopOn = true
        lastLoopStartMs = loopStartMs
        lastLoopEndMs = loopEndMs
    }

    override fun clearLoop() {
        loopOn = false
        loopStartMs = 0L
        loopEndMs = 0L
        lastLoopStartMs = -1L
        lastLoopEndMs = -1L
        _state.update { it.copy(loopWrapCount = 0L) }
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
        lastChannelIso = channelIso
        lastMetronomeOn = metronomeOn
        lastBpm = if (bpm > 1f) bpm else 120f
        pendingCountInBeats = countInBeats.coerceAtLeast(0)
        lastCountInBeats = pendingCountInBeats
    }

    override fun configureDsp(config: DspConfig) {
        lastDsp = config
    }

    override fun configureNextDsp(config: DspConfig) {
        lastNextDsp = config
    }

    override fun pause() {
        stopTicker()
        _state.update { it.copy(isPlaying = false) }
    }

    override fun seekTo(positionMs: Long) {
        val duration = _state.value.durationMs
        val clamped = positionMs.coerceIn(0L, max(0L, duration))
        emit(TransportEvent.Type.Discontinuity, currentToken, arg0 = clamped, arg1 = 1L)
        if (duration > 0 && clamped >= duration) emit(TransportEvent.Type.EndOfStream, currentToken)
        _state.update {
            it.copy(
                positionMs = clamped,
                ended = duration > 0 && clamped >= duration,
            )
        }
    }

    override fun release() {
        stopTicker()
        currentToken = 0L
        nextToken = 0L
        lastStemUris = emptyList()
        lastStemGains = floatArrayOf()
        _state.value = EnginePlaybackState()
    }

    /** Like [NativeAudioEngine.rejectPreparation]: release, then latch the failure on [state]. */
    override fun rejectPreparation(uri: String, message: String) {
        release()
        _state.value = EnginePlaybackState(error = EnginePlaybackError(uri, EngineFailureStage.PREPARE, message))
    }

    override suspend fun prepareStems(
        lanes: List<StemLaneSpec>,
        durationMs: Long,
        startPositionMs: Long,
        logicalUri: String,
    ) {
        lastStemUris = lanes.map { it.uri }
        lastStemGains = FloatArray(lanes.size) { 1f }
        pendingIncomingStems = emptyList()
        pendingIncomingLogicalUri = null
        prepare(logicalUri, durationMs, startPositionMs)
        lastStemUris = lanes.map { it.uri }
    }

    override suspend fun prepareIncomingStems(
        lanes: List<StemLaneSpec>,
        durationMs: Long,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean {
        if (lanes.isEmpty()) return false
        pendingIncomingStems = lanes.map { it.uri }
        pendingIncomingDurationMs = max(0L, durationMs)
        pendingIncomingStartMs = startPositionMs.coerceAtLeast(0L)
        pendingIncomingLogicalUri = logicalUri
        pendingNextUri = null
        nextToken = ++tokenCounter
        _state.update { it.copy(hasNextPrepared = true, nextUri = logicalUri) }
        return true
    }

    @Suppress("UNUSED_PARAMETER")
    override fun beginVariantSwap(crossfadeMs: Long) {
        val incomingLogical = pendingIncomingLogicalUri
        if (incomingLogical != null && pendingIncomingStems.isNotEmpty()) {
            lastStemUris = pendingIncomingStems
            if (lastStemGains.size != pendingIncomingStems.size) {
                lastStemGains = FloatArray(pendingIncomingStems.size) { 1f }
            }
            val pos = pendingIncomingStartMs.coerceIn(0L, max(0L, pendingIncomingDurationMs))
            pendingIncomingStems = emptyList()
            pendingIncomingLogicalUri = null
            pendingNextUri = null
            armedCrossfadeMs = -1L
            _state.update {
                it.copy(
                    preparedUri = incomingLogical,
                    durationMs = pendingIncomingDurationMs,
                    positionMs = pos,
                    hasNextPrepared = false,
                    nextUri = null,
                    transitionComplete = false,
                    ended = false,
                )
            }
            return
        }
        val uri = pendingNextUri ?: return
        val dur = pendingNextDurationMs
        val pos = pendingNextStartMs.coerceIn(0L, max(0L, dur))
        pendingNextUri = null
        armedCrossfadeMs = -1L
        lastStemUris = emptyList()
        lastStemGains = floatArrayOf()
        _state.update {
            it.copy(
                preparedUri = uri,
                durationMs = dur,
                positionMs = pos,
                hasNextPrepared = false,
                nextUri = null,
                transitionComplete = false,
                ended = false,
            )
        }
    }

    override fun setStemGains(linearGains: FloatArray) {
        lastStemGains = linearGains.copyOf()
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
                if (loopOn && loopEndMs > loopStartMs && next >= loopEndMs) {
                    // §8.7 wrap: 5 ms xfade is sub-tick here; count the wrap and jump to A.
                    _state.update {
                        it.copy(
                            positionMs = loopStartMs,
                            loopWrapCount = it.loopWrapCount + 1,
                            ended = false,
                            isPlaying = true,
                        )
                    }
                    emit(TransportEvent.Type.LoopWrap, currentToken, arg0 = _state.value.loopWrapCount)
                    continue
                }
                val failAt = snapshot.preparedUri?.let { midTrackFailures[it] }
                if (failAt != null && next >= failAt) {
                    if (failMidTrack(snapshot, failAt)) continue
                    break
                }
                val atEnd = snapshot.durationMs > 0 && next >= snapshot.durationMs
                if (atEnd && pendingNextUri != null && armedCrossfadeMs == 0L) {
                    promoteNext()
                    continue
                }
                // Like native: a prepared-but-unarmed next lane does not promote; the primary ends.
                val ended = atEnd
                if (ended && endedFlagLagMs > 0L) {
                    _state.update { it.copy(positionMs = next, isPlaying = false, ended = false) }
                    endedCount += 1
                    emit(TransportEvent.Type.EndOfStream, currentToken)
                    val lag = endedFlagLagMs
                    scope.launch {
                        delay(lag)
                        _state.update { it.copy(ended = true) }
                    }
                    break
                }
                _state.update {
                    it.copy(
                        positionMs = next,
                        isPlaying = !ended,
                        ended = ended,
                    )
                }
                if (ended) {
                    endedCount += 1
                    emit(TransportEvent.Type.EndOfStream, currentToken)
                    break
                }
            }
        }
    }

    private fun promoteNext() {
        val uri = pendingNextUri ?: return
        val dur = pendingNextDurationMs
        val start = pendingNextStartMs.coerceIn(0L, max(0L, dur))
        pendingNextUri = null
        armedCrossfadeMs = -1L
        promotions += 1
        _state.value = EnginePlaybackState(
            isPlaying = true,
            positionMs = start,
            durationMs = dur,
            preparedUri = uri,
            ended = false,
            hasNextPrepared = false,
            nextUri = null,
            transitionComplete = true,
        )
        currentToken = nextToken
        nextToken = 0L
        emit(TransportEvent.Type.TrackBoundary, currentToken)
        startTicker()
    }

    /**
     * Native BN-231 behaviour at a mid-track decode error. Returns true when playback continues
     * on the pre-opened next item.
     */
    private fun failMidTrack(snapshot: EnginePlaybackState, atMs: Long): Boolean {
        val failed = currentToken
        if (pendingNextUri != null) {
            emit(TransportEvent.Type.DecodeError, failed, arg0 = 2L, arg1 = atMs, arg2 = 1L)
            promoteNext()
            return true
        }
        _state.update {
            it.copy(
                positionMs = atMs,
                isPlaying = false,
                error = EnginePlaybackError(snapshot.preparedUri, EngineFailureStage.PREPARE, "Audio decoding failed"),
            )
        }
        emit(TransportEvent.Type.DecodeError, failed, arg0 = 2L, arg1 = atMs, arg2 = 0L)
        return false
    }

    private fun stopTicker() {
        tickJob?.cancel()
        tickJob = null
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
