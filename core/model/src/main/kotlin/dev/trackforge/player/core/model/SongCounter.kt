package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * §4 `song_counters` / §7 [R7-12]: lifetime totals per song, rebuildable from `play_events`.
 * [playCount] counts completed events; [firstPlayedAt] and [lastPlayedAt] are the start times of
 * the first and last completed ones (null = never completed).
 */
@Entity(tableName = "song_counters")
data class SongCounter(
    @PrimaryKey val songId: Long,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    val firstPlayedAt: Long? = null,
    val lastPlayedAt: Long? = null,
)
