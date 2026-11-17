package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * §4 `song_counters` / §7 [R7-12] (v13): per-song lifetime counters, so search ranking and
 * "most played" never classify play_events in Kotlin. Backfilled by Migration12To13 from
 * play_events (counted = completed; skip = effective endReason SKIP and not completed) and
 * rebuildable from them; maintained in the event-close transaction (M2-B3).
 */
@Entity(tableName = "song_counters", indices = [Index("playCount")])
data class SongCounter(
    @PrimaryKey val songId: Long,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    /** startedAt of the first / latest listen event of any kind; null = never. */
    val firstPlayedAt: Long? = null,
    val lastPlayedAt: Long? = null,
)
