package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.PracticeState

/**
 * Per-song practice memory (§11 / §19.6).
 *
 * When on (default), the stored overlay is restored on song load.
 * When off, playback starts from defaults; session tweaks are not written back.
 */
object PracticeMemory {

    fun isOn(raw: String): Boolean = raw.toBooleanStrictOrNull() ?: true

    fun defaults(songId: Long, formantPreserve: Boolean = true): PracticeState =
        PracticeState(songId = songId, formantPreserve = formantPreserve)

    fun effective(
        stored: PracticeState,
        memoryOn: Boolean,
        formantPreserve: Boolean = stored.formantPreserve,
    ): PracticeState = if (memoryOn) stored else defaults(stored.songId, formantPreserve)
}
