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

    /**
     * §11 [R11-28] / §8.7 [R8.7-06]: `practice_state.bpm` seeds from the song's tag BPM
     * (`songs.tagBpm`) while it is unset (≤ 1). A stored or tap-tempo BPM always wins. Out-of-range
     * tags (outside the 30–300 tap-tempo range) are ignored (BN-261).
     */
    fun withTagBpm(state: PracticeState, tagBpm: Float?): PracticeState {
        if (state.bpm > 1f || tagBpm == null || tagBpm.isNaN()) return state
        if (tagBpm < MIN_TAG_BPM || tagBpm > MAX_TAG_BPM) return state
        return state.copy(bpm = tagBpm)
    }

    private const val MIN_TAG_BPM = 30f
    private const val MAX_TAG_BPM = 300f
}
