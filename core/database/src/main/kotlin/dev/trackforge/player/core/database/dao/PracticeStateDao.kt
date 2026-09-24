package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.PracticeState
import kotlinx.coroutines.flow.Flow

@Dao
interface PracticeStateDao {
    @Query("SELECT * FROM practice_state WHERE songId = :songId")
    fun observeBySong(songId: Long): Flow<PracticeState?>

    @Query("SELECT * FROM practice_state WHERE songId = :songId")
    suspend fun getBySong(songId: Long): PracticeState?

    @Upsert
    suspend fun upsert(state: PracticeState)

    @Query("DELETE FROM practice_state WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
