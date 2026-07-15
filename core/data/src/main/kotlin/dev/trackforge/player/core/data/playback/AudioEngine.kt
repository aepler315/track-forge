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

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** Tear down the current prepare; safe to call when nothing is prepared. */
    fun release()

    /** Push DSP bus parameters (RG / EQ / limiter / dither). No-op for simulated engines. */
    fun configureDsp(config: DspConfig) {}
}

data class EnginePlaybackState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val preparedUri: String? = null,
    /** Latches true when position reaches duration while playing; cleared on prepare/seek/play. */
    val ended: Boolean = false,
)
