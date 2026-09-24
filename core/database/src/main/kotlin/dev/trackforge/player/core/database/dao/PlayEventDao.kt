package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.trackforge.player.core.model.PlayEvent
import kotlinx.coroutines.flow.Flow

@Dao
interface PlayEventDao {
    @Insert
    suspend fun insert(event: PlayEvent): Long

    @Query("SELECT * FROM play_events WHERE startedAt >= :windowStartMs AND startedAt < :windowEndMs")
    suspend fun getInWindow(windowStartMs: Long, windowEndMs: Long): List<PlayEvent>

    @Query("SELECT * FROM play_events WHERE songId = :songId ORDER BY startedAt DESC")
    fun observeBySong(songId: Long): Flow<List<PlayEvent>>

    @Query("SELECT COUNT(*) FROM play_events")
    suspend fun count(): Int
}
