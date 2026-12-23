package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import dev.trackforge.player.core.model.PlayEvent
import kotlinx.coroutines.flow.Flow

@Dao
interface PlayEventDao {
    @Insert
    suspend fun insert(event: PlayEvent): Long

    /** Recomputes one song's `song_counters` row from its events (§7 [R7-12]). */
    @Query("$COUNTERS_FROM_EVENTS WHERE songId = :songId GROUP BY songId")
    suspend fun refreshCounters(songId: Long)

    /** Inserts a closed event and brings `song_counters` up to date with it, atomically. */
    @Transaction
    suspend fun insertCounted(event: PlayEvent): Long {
        val id = insert(event)
        refreshCounters(event.songId)
        return id
    }

    @Query("SELECT * FROM play_events WHERE startedAt >= :windowStartMs AND startedAt < :windowEndMs")
    suspend fun getInWindow(windowStartMs: Long, windowEndMs: Long): List<PlayEvent>

    @Query("SELECT * FROM play_events WHERE songId = :songId ORDER BY startedAt DESC")
    fun observeBySong(songId: Long): Flow<List<PlayEvent>>

    @Query("SELECT COUNT(*) FROM play_events")
    suspend fun count(): Int
}
