package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.PracticeLoop
import kotlinx.coroutines.flow.Flow

@Dao
interface PracticeLoopDao {
    @Query("SELECT * FROM practice_loops WHERE songId = :songId ORDER BY position")
    fun observeBySong(songId: Long): Flow<List<PracticeLoop>>

    @Query("SELECT * FROM practice_loops WHERE songId = :songId ORDER BY position")
    suspend fun getBySong(songId: Long): List<PracticeLoop>

    @Upsert
    suspend fun upsertAll(loops: List<PracticeLoop>)

    @Query("DELETE FROM practice_loops WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
