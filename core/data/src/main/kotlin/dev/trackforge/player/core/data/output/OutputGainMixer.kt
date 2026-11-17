package dev.trackforge.player.core.data.output

import dev.trackforge.player.core.data.playback.AudioEngine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sums the independent engine output-gain attenuators (§8.1 output gain): the audio-focus duck
 * (§9.2 R9.2-02, Duck level) and the sleep-timer fade (§9 R9-21). Each owner sets only its own
 * term, so un-ducking after a call never cancels a running sleep fade and vice versa.
 */
@Singleton
class OutputGainMixer @Inject constructor(
    private val audioEngine: AudioEngine,
) {
    private var focusDuckDb = 0f
    private var sleepFadeDb = 0f

    @Synchronized
    fun setFocusDuckDb(db: Float) {
        focusDuckDb = db.coerceIn(MIN_DB, 0f)
        push()
    }

    @Synchronized
    fun setSleepFadeDb(db: Float) {
        sleepFadeDb = db.coerceIn(MIN_DB, 0f)
        push()
    }

    @get:Synchronized
    val totalDb: Float get() = (focusDuckDb + sleepFadeDb).coerceAtLeast(MIN_DB)

    private fun push() {
        audioEngine.setDuckGainDb(totalDb)
    }

    companion object {
        /** Floor for the summed attenuation (−96 dB ≈ silence at 16-bit). */
        const val MIN_DB = -96f
    }
}
