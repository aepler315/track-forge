package dev.trackforge.player.core.data.playback

/**
 * §9.2 R9.2-01/§9 R9-24: transport asks for audio focus *before* the engine starts. The production
 * gate is [dev.trackforge.player.core.data.output.AudioFocusController]; it attaches itself at
 * start-up (setter, not constructor, to avoid a PlaybackController ↔ focus-controller cycle).
 */
fun interface FocusGate {
    /** True when playback may start (focus granted or already held). */
    fun requestFocus(): Boolean

    companion object {
        /** Used until a real gate is attached (unit tests, early start-up). */
        val AlwaysGranted = FocusGate { true }
    }
}