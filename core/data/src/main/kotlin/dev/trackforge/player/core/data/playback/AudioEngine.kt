package dev.trackforge.player.core.data.playback

import dev.trackforge.player.engine.audio.DspConfig
import kotlinx.coroutines.flow.StateFlow

/**
 * Decode/render backend for a single prepared URI (§8). Media3 never implements this —
 * it only wraps session/notification surfaces. Production binding: [NativeAudioEngine]
 * (Oboe + decode lane). Tests use [SimulatedAudioEngine].
 */
interface AudioEngine {
    val state: StateFlow<EnginePlaybackState>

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
}

data class EnginePlaybackState(
    val isPlaying: Boolean = false,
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
)
