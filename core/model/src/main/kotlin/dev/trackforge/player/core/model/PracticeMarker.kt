package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A named, colored cue point on a song (§4 / §11) — a single jump-to position,
 * independent of any [PracticeLoop]. `position` is a dense 0-based display order.
 */
@Entity(tableName = "practice_markers", indices = [Index("songId")])
data class PracticeMarker(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val label: String,
    val positionMs: Long,
    val colorArgb: Int = PracticeLoop.DEFAULT_COLOR,
    val position: Int,
)
