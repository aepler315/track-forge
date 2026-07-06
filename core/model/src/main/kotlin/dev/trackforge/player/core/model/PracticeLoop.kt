package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A saved A-B loop region on a song (practice suite, M3 — no in-repo spec section anchor exists
 * for this feature yet). `speedPct` is the playback speed to apply while this loop is active (100
 * = normal speed). `position` is a dense 0-based display ordering among a song's loops, same
 * convention as [QueueItem]/[PlaylistItem].
 */
@Entity(tableName = "practice_loops")
data class PracticeLoop(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val name: String,
    val startMs: Long,
    val endMs: Long,
    val speedPct: Int = 100,
    val position: Int,
)
