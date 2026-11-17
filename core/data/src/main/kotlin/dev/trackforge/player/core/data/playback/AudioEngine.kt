package dev.trackforge.player.core.data.playback

import dev.trackforge.player.engine.audio.DspConfig
import dev.trackforge.player.engine.audio.OutputConfig
import dev.trackforge.player.engine.audio.OutputStreamInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Decode/render backend for a single prepared URI (§8). Media3 never implements this —
 * it only wraps session/notification surfaces. Production binding: [NativeAudioEngine]
 * (Oboe + decode lane). Tests use [SimulatedAudioEngine].
 */
interface AudioEngine {
    fun rejectPreparation(uri: String, message: String) { release() }
    val state: StateFlow<EnginePlaybackState>

    /**
     * §8.3b [R8.3b-01] typed transport events, in engine order, never merged or coalesced
     * (BN-232). [state] already reflects an event when it is emitted. Engines without an event
     * ring emit nothing.
     */
    val transportEvents: Flow<TransportEvent> get() = emptyFlow()

    /** The engine's token for the current item (matches [TransportEvent.itemToken]); 0 when unknown. */
    fun currentItemToken(): Long = 0L

    /** The clock [TransportEvent.presentationNanos] is on (CLOCK_MONOTONIC). */
    fun monotonicNanos(): Long = System.nanoTime()

    /**
     * Load [uri] (typically a SAF document URI string) and set duration/start position.
     * Does not start playback — call [play] separately.
     */
    suspend fun prepare(uri: String, durationMs: Long, startPositionMs: Long = 0L)

    /**
     * Pre-open the following track for gapless / crossfade without stopping the current one.
     * No-op for simulated engines unless overridden.
     */
    suspend fun prepareNext(uri: String, durationMs: Long, startPositionMs: Long = 0L) {}

    /**
     * Arm transition into the pre-opened next track.
     * [crossfadeMs] 0 = gapless cut at EOS; >0 = equal-power crossfade starting now.
     */
    fun beginTransition(crossfadeMs: Long) {}

    fun cancelNext() {}

    /**
     * Manual skip with a 0 ms crossfade onto the pre-opened next track (§9): promote it
     * immediately instead of arming gapless. Raises the transition-complete latch.
     * Returns false when nothing could be promoted — callers then hard-prepare.
     */
    fun promoteNextNow(): Boolean = false

    /**
     * §19.4 / §8.6 output configuration (performance mode, bit depth, buffer size,
     * resampler quality, resolved forced rate, routed sink rates). No-op for simulated engines.
     */
    fun configureOutput(config: OutputConfig) {}

    /** Negotiated output stream parameters for the tech readout (R8.6-10). */
    fun outputInfo(): OutputStreamInfo = OutputStreamInfo()

    /**
     * §8.1 [R8.1-07] spectrum tap (BN-213): on only while a spectrum consumer is visible (§8.9).
     * No-op for engines without one.
     */
    fun setSpectrumEnabled(enabled: Boolean) {}

    /**
     * Off the audio thread: the newest spectrum as `out.size` log-spaced bands in dBFS between
     * [minHz] and [maxHz]. False (and [out] untouched) when no spectrum is available.
     */
    fun readSpectrum(out: FloatArray, minHz: Float, maxHz: Float): Boolean = false

    /**
     * Live engine (output stream) rate in Hz: the rate the DSP bus designs its filters at, so the
     * EQ editor flags R12-02 clamped bands against it (§12). Holds the last known rate while no
     * stream is open; [DEFAULT_ENGINE_RATE_HZ] until the first one is negotiated.
     */
    val engineRateHz: StateFlow<Int> get() = DEFAULT_ENGINE_RATE

    companion object {
        /** Engine default stream rate (`DspConfig.sampleRate`), used until a stream reports one. */
        const val DEFAULT_ENGINE_RATE_HZ = 48_000

        private val DEFAULT_ENGINE_RATE: StateFlow<Int> =
            kotlinx.coroutines.flow.MutableStateFlow(DEFAULT_ENGINE_RATE_HZ).asStateFlow()

        /** Next value of [engineRateHz]: a reported rate ≤ 0 (no stream open) keeps [previous]. */
        fun nextEngineRate(previous: Int, reportedHz: Int): Int = if (reportedHz > 0) reportedHz else previous
    }

    /**
     * True once after the output route was lost and the engine rebuilt its stream;
     * the host should then re-resolve the output profile (§8.6 route change).
     */
    fun takeRouteLost(): Boolean = false

    /**
     * Sample-accurate end of the current play window (cue end / play-window end) in
     * source-time ms, so the gapless join lands on that sample (§8.2 / §8.7). ≤0 clears.
     */
    fun setWindowEnd(endMs: Long) {}

    /** Window end for the pre-opened next track. ≤0 clears. */
    fun setNextWindowEnd(endMs: Long) {}

    /** Clear the transition-complete latch after the host adopts the new queue item. */
    fun clearTransitionComplete() {}

    /**
     * Close and reopen the output stream (route change §8.6). Preserves decode lanes
     * and optionally resumes playback at [resumePositionMs].
     * [sampleRateOverrideHz] null = keep current/match-source policy.
     */
    fun rebuildStream(
        sampleRateOverrideHz: Int? = null,
        resumePlaying: Boolean = false,
        resumePositionMs: Long = 0L,
    ) {
    }

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** Tear down the current prepare; safe to call when nothing is prepared. */
    fun release()

    /** Push DSP bus parameters (RG / EQ / limiter / dither / spatial). No-op for simulated engines. */
    fun configureDsp(config: DspConfig) {}

    /**
     * §8.1 dual front end: per-track DSP (trim, ReplayGain, tempo/pitch) of the pre-opened
     * next song, used by its own front end during a crossfade and stepped in at a gapless
     * join. The current song's graph is left alone.
     */
    fun configureNextDsp(config: DspConfig) {}

    /** §9 queue transition into pre-opened incoming stems ([crossfadeMs] 0 = gapless at the end). */
    fun beginStemTransition(crossfadeMs: Long) {}

    /** Extra output gain for audio-focus ducking (0 = unity, negative dB). */
    fun setDuckGainDb(db: Float) {}

    /**
     * Open N stem lanes in sample-sync (§8.4). Replaces the current primary prepare.
     * [logicalUri] is the host identity reported as [EnginePlaybackState.preparedUri].
     */
    suspend fun prepareStems(
        lanes: List<StemLaneSpec>,
        durationMs: Long,
        startPositionMs: Long,
        logicalUri: String,
    ) {
        val first = lanes.firstOrNull() ?: return
        prepare(first.uri, durationMs, startPositionMs)
    }

    /**
     * Pre-open stem lanes for a variant swap without stopping the current graph (§8.4).
     * Returns false when nothing was opened; callers then hard-prepare.
     */
    suspend fun prepareIncomingStems(
        lanes: List<StemLaneSpec>,
        durationMs: Long,
        startPositionMs: Long,
        logicalUri: String,
    ): Boolean {
        prepareStems(lanes, durationMs, startPositionMs, logicalUri)
        return lanes.isNotEmpty()
    }

    /**
     * Equal-power swap from the current graph into the pre-opened next/incoming lanes
     * at the current source-time position. Queue identity is unchanged.
     * [crossfadeMs] 0 = instant promote.
     */
    fun beginVariantSwap(crossfadeMs: Long) {}

    /** Per-lane linear gains (0 = mute). No-op for engines without stem lanes. */
    fun setStemGains(linearGains: FloatArray) {}

    /**
     * Practice overlay (§8.7 / §11): channel isolation, metronome, optional count-in
     * beats that gate decode until they elapse.
     */
    /**
     * §8.7 A-B loop in source-time (engine-absolute) milliseconds.
     * Native wrap is sample-accurate with a 5 ms internal equal-power crossfade.
     * [endMs] <= [startMs] clears. [loopWrapCount] on [EnginePlaybackState] increments
     * each wrap so the host can count trainer passes / finite play-count.
     */
    fun setLoop(startMs: Long, endMs: Long) {}
    fun clearLoop() {}

    fun setPracticeOverlay(
        channelIso: Int,
        metronomeOn: Boolean,
        bpm: Float,
        timeSigNum: Int,
        timeSigDen: Int,
        downbeatOffsetMs: Long,
        metronomeGain: Float,
        countInBeats: Int,
    ) {
    }
}

/** One stem file to open as a decode lane. */
data class StemLaneSpec(
    val uri: String,
    val durationMs: Long,
)

data class EnginePlaybackState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val preparedUri: String? = null,
    /** Latches true when position reaches duration while playing; cleared on prepare/seek/play. */
    val ended: Boolean = false,
    /** Next track has been pre-opened for gapless/crossfade. */
    val hasNextPrepared: Boolean = false,
    val nextUri: String? = null,
    /**
     * Native lane promoted next → current (gapless or post-crossfade).
     * Host should adopt the queue item without a full re-prepare, then clear the latch.
     */
    val transitionComplete: Boolean = false,
    /** Increments each time the engine wraps an active A-B loop (§8.7). */
    val loopWrapCount: Long = 0L,
    /**
     * §3.4: latest transport failure, latched until the next successful [AudioEngine.prepare]
     * (or [AudioEngine.release]). Null while healthy. Engines must set this instead of
     * logging alone; see [EnginePlaybackError].
     */
    val error: EnginePlaybackError? = null,
)

/** Where an engine transport failure originated — drives severity and UI copy (§3.4). */
enum class EngineFailureStage {
    /** Primary FD prepare threw (URI-only silence-clock fallback was attempted). */
    PREPARE,
    /** Only the URI silence clock could be prepared — no audio will decode. */
    PREPARE_FALLBACK,
    /** Gapless/crossfade prefetch of the next lane failed (hard prepare will run at EOS). */
    PREPARE_NEXT,
    /** Transition arm/cancel failed. */
    TRANSITION,
    /** Route-change output stream rebuild failed. */
    OUTPUT_STREAM,
    /** Stem lane open/prepare failed (mix will be incomplete or silent). */
    STEMS,
    /** Variant swap arming failed. */
    VARIANT_SWAP,
}

data class EnginePlaybackError(
    /** Logical request URI, when known (may carry #cue=N). */
    val uri: String?,
    val stage: EngineFailureStage,
    val message: String,
)
