package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** How a [QueueItem] entered the explicit queue (§9) — governs where the next insert lands. */
enum class QueueItemSource {
    PLAY_NEXT,
    APPEND,
    /**
     * Supplied by the playback context (§9 R9-01/R9.1-03): bulk-loaded by a play-all/shuffle or
     * materialised by play-in-context / auto-continue. Never part of "Up next" — a new context
     * replaces upcoming CONTEXT rows while user PLAY_NEXT/APPEND rows survive (R9-05).
     * Stored by name (Converters), so adding it needs no schema migration.
     */
    CONTEXT,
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
