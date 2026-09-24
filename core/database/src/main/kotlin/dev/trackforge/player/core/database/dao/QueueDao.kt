package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.QueueItem
import kotlinx.coroutines.flow.Flow

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_items ORDER BY position")
    fun observeAll(): Flow<List<QueueItem>>

    @Query("SELECT * FROM queue_items ORDER BY position")
    suspend fun getAll(): List<QueueItem>

    @Upsert
    suspend fun upsertAll(items: List<QueueItem>)

    @Query("DELETE FROM queue_items")
    suspend fun clear()
}
