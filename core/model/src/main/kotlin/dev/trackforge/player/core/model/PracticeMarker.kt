package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A named cue point on a song (practice suite, M3) — a single jump-to position, independent of
 * any [PracticeLoop]. `position` is a dense 0-based display ordering among a song's markers.
 */
@Entity(tableName = "practice_markers")
data class PracticeMarker(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val label: String,
    val positionMs: Long,
    val position: Int,
)
