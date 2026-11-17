package dev.trackforge.player.core.data.playback

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §12 [R12-04] live spectrum for the EQ editor overlay (`eq.spectrumOverlay`, BN-213).
 *
 * While at least one [frames] collector is active the engine's spectrum tap is on; when the last
 * one stops it is switched off again, so the audio callback only copies samples while the overlay
 * is on screen (§8.9). Frames are read on [dispatcher] (never the audio thread) at most every
 * [FRAME_INTERVAL_MS] (≤ 30 fps), each a fresh array of dBFS values, log-spaced bands from
 * [minHz] to [maxHz].
 */
@Singleton
class SpectrumFeed internal constructor(
    private val engine: AudioEngine,
    private val dispatcher: CoroutineDispatcher,
) {
    @Inject constructor(engine: AudioEngine) : this(engine, Dispatchers.Default)

    // The count and the engine switch change together under [lock]: with a bare atomic count, a
    // collector stopping (count 1 -> 0) and one starting (0 -> 1, enable) could interleave so the
    // stopping collector's disable landed last and left the tap off while the new one collected.
    private val lock = Any()
    private var consumers = 0

    fun frames(bands: Int, minHz: Float, maxHz: Float): Flow<FloatArray> = flow {
        require(bands > 0) { "bands must be positive" }
        synchronized(lock) { if (consumers++ == 0) engine.setSpectrumEnabled(true) }
        try {
            val buffer = FloatArray(bands)
            while (true) {
                if (engine.readSpectrum(buffer, minHz, maxHz)) emit(buffer.copyOf())
                delay(FRAME_INTERVAL_MS)
            }
        } finally {
            synchronized(lock) { if (--consumers == 0) engine.setSpectrumEnabled(false) }
        }
    }.flowOn(dispatcher)

    companion object {
        /** 34 ms ≈ 29.4 fps, inside the ≤ 30 fps budget. */
        const val FRAME_INTERVAL_MS = 34L

        /** Bottom of the overlay's dBFS scale: quieter bands sit on the plot floor. */
        const val FLOOR_DBFS = -90f

        /**
         * Maps a band level in dBFS onto the EQ plot's ±[rangeDb] axis: [FLOOR_DBFS] → −rangeDb,
         * 0 dBFS → +rangeDb, clamped. The overlay is a level picture behind the response curve,
         * not a reading on the curve's gain scale.
         */
        fun toPlotDb(dbfs: Float, rangeDb: Float): Float {
            val t = ((dbfs - FLOOR_DBFS) / -FLOOR_DBFS).coerceIn(0f, 1f)
            return -rangeDb + 2f * rangeDb * t
        }
    }
}
