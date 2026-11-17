package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Per-song practice settings (practice suite, M3) — one row per song, keyed directly by [songId]
 * (not autoGenerate) rather than a singleton id like [PlaybackState], since every practiced song
 * gets its own row. `activeLoopId` points at the [PracticeLoop] the player should currently be
 * repeating; null means practice mode has no loop selected (plays the whole song at `speedPct`).
 */
@Entity(tableName = "practice_state")
data class PracticeState(
    @PrimaryKey val songId: Long,
    val activeLoopId: Long? = null,
    /** Playback speed percent (25…200); 100 = normal. Maps to stretch tempoRatio. */
    val speedPct: Int = 100,
    /** Coarse pitch shift in semitones (−12…+12). */
    val pitchSemitones: Int = 0,
    /** Fine pitch in cents (−100…+100). */
    val pitchCents: Int = 0,
    /** Formant preserve under pitch shift (§8.5 / §19.6). */
    val formantPreserve: Boolean = true,
    val lastPositionMs: Long = 0,
    /** 0 = unset (metronome falls back to 120). */
    val bpm: Float = 0f,
    val timeSigNum: Int = 4,
    val timeSigDen: Int = 4,
    val downbeatOffsetMs: Long = 0,
    /** Per-song trim, pre-RG, ±15 dB (§11). */
    val trimDb: Float = 0f,
    val notes: String = "",
    /** 0 = both, 1 = left only, 2 = right only (§11 channel isolation). */
    val channelIso: Int = 0,
    val metronomeOn: Boolean = false,
    /** §4: epoch ms of the last write (set by PracticeRepository on every save); 0 = legacy row. */
    val updatedAt: Long = 0,
) {
    companion object {
        const val ISO_BOTH = 0
        const val ISO_LEFT = 1
        const val ISO_RIGHT = 2
    }
}
