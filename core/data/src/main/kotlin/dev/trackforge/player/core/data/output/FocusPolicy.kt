package dev.trackforge.player.core.data.output

/**
 * §9 R9-24 / §9.2 R9.2-02 / §19.12 audio-focus decisions, kept pure so they can be unit-tested
 * without an AudioManager.
 */
object FocusPolicy {

    enum class TransientAction {
        /** Attenuate by the Duck level as engine output gain. */
        DUCK,
        /** Pause; resume on regain per Resume after interruption. */
        PAUSE,
        /** Pause because a call is ringing/active; resume on regain per Resume after call. */
        PAUSE_FOR_CALL,
    }

    // AudioManager.MODE_* values (stable platform constants).
    const val MODE_RINGTONE = 1
    const val MODE_IN_CALL = 2
    const val MODE_IN_COMMUNICATION = 3

    fun isCallMode(mode: Int): Boolean =
        mode == MODE_RINGTONE || mode == MODE_IN_CALL || mode == MODE_IN_COMMUNICATION

    /**
     * Calls always pause. Plain LOSS_TRANSIENT always pauses (R19.12-06). Only a may-duck loss
     * honours the Transient focus loss setting (`duck` default, or `pause`).
     */
    fun onTransientLoss(canDuck: Boolean, transientSetting: String, audioMode: Int): TransientAction = when {
        isCallMode(audioMode) -> TransientAction.PAUSE_FOR_CALL
        !canDuck -> TransientAction.PAUSE
        transientSetting == "pause" -> TransientAction.PAUSE
        else -> TransientAction.DUCK
    }

    /** Resume only playback that the interruption itself suppressed (R9-25). */
    fun shouldResume(
        pausedForFocus: Boolean,
        pausedForCall: Boolean,
        resumeAfterCall: Boolean,
        resumeAfterInterruption: Boolean,
    ): Boolean {
        if (!pausedForFocus) return false
        return if (pausedForCall) resumeAfterCall else resumeAfterInterruption
    }
}
