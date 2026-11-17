package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.model.RepeatMode

/** §19.3 Tap action on song (R9-05 definitions). */
enum class TapAction {
    PLAY_IN_CONTEXT,
    PLAY_ONLY,
    ENQUEUE,
    ASK,
}

/** What a song tap did; [ASK] means the caller must show the shared chooser sheet. */
enum class TapOutcome {
    PLAYED_IN_CONTEXT,
    PLAYED_ONLY,
    ENQUEUED,
    /** Nothing was current, so Enqueue started playback instead. */
    PLAYED_FROM_ENQUEUE,
    ASK,
}

/** Encodings of the §19.3 queue settings (registry option values). */
object QueueSettings {
    fun parseTapAction(raw: String): TapAction = when (raw) {
        "play_only" -> TapAction.PLAY_ONLY
        "enqueue" -> TapAction.ENQUEUE
        "ask" -> TapAction.ASK
        else -> TapAction.PLAY_IN_CONTEXT
    }

    /** R9-02: `immediate` = "Immediately next"; anything else = after the pending Play-Next block. */
    fun isImmediatePlayNext(raw: String): Boolean = raw == "immediate"

    fun parseRepeat(raw: String): RepeatMode = when (raw) {
        "queue" -> RepeatMode.QUEUE
        "one" -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }

    fun encodeRepeat(mode: RepeatMode): String = when (mode) {
        RepeatMode.OFF -> "off"
        RepeatMode.QUEUE -> "queue"
        RepeatMode.ONE -> "one"
    }
}
