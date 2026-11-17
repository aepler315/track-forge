package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** How a [QueueItem] entered the explicit queue (§9) — governs where the next insert lands. */
enum class QueueItemSource {
    PLAY_NEXT,
    APPEND,
}

/**
 * One entry in the explicit queue (§9). `position` is a dense 0-based ordering maintained by
 * QueueRepository on every mutation — callers should not assume it's stable across operations,
 * only that ascending `position` is playback order at read time.
 */
@Entity(tableName = "queue_items", indices = [Index("position")])
data class QueueItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val position: Int,
    val source: QueueItemSource,
    val addedAt: Long = 0,
)
