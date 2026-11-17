package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A saved A-B loop region on a song (§4 / §8.7 / §11).
 *
 * `playCount` 0 = ∞ (wrap forever). A positive N plays the region N times then
 * deactivates. `colorArgb` tints the waveform region and the loop rail.
 * `position` is a dense 0-based display order among the song's loops.
 */
@Entity(tableName = "practice_loops", indices = [Index("songId")])
data class PracticeLoop(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val name: String,
    val startMs: Long,
    val endMs: Long,
    val speedPct: Int = 100,
    val playCount: Int = 0,
    val colorArgb: Int = DEFAULT_COLOR,
    val position: Int,
) {
    companion object {
        val DEFAULT_COLOR: Int = 0xFF3F51B5.toInt()
    }
}
