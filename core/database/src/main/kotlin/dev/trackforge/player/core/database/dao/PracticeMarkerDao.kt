package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.PracticeMarker
import kotlinx.coroutines.flow.Flow

@Dao
interface PracticeMarkerDao {
    @Query("SELECT * FROM practice_markers WHERE songId = :songId ORDER BY position")
    fun observeBySong(songId: Long): Flow<List<PracticeMarker>>

    @Query("SELECT * FROM practice_markers WHERE songId = :songId ORDER BY position")
    suspend fun getBySong(songId: Long): List<PracticeMarker>

    @Upsert
    suspend fun upsertAll(markers: List<PracticeMarker>)

    @Query("DELETE FROM practice_markers WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
