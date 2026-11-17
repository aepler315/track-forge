package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.RecentHidden
import kotlinx.coroutines.flow.Flow

/** §18.1 [R18.1-08] Recently played "Remove item" store (v13). Basic CRUD; M2-C4 consumes it. */
@Dao
interface RecentHiddenDao {
    @Query("SELECT * FROM recent_hidden")
    fun observeAll(): Flow<List<RecentHidden>>

    @Query("SELECT * FROM recent_hidden WHERE songId = :songId")
    suspend fun get(songId: Long): RecentHidden?

    @Upsert
    suspend fun upsert(row: RecentHidden)

    @Query("DELETE FROM recent_hidden WHERE songId = :songId")
    suspend fun delete(songId: Long)

    @Query("DELETE FROM recent_hidden")
    suspend fun deleteAll()
}
