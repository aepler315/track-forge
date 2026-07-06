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
    val speedPct: Int = 100,
    val lastPositionMs: Long = 0,
)
