package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.StemSet
import kotlinx.coroutines.flow.Flow

@Dao
interface StemSetDao {
    @Query("SELECT * FROM stem_sets WHERE songId = :songId LIMIT 1")
    suspend fun getBySong(songId: Long): StemSet?

    @Query("SELECT * FROM stem_sets WHERE songId = :songId LIMIT 1")
    fun observeBySong(songId: Long): Flow<StemSet?>

    @Query("SELECT * FROM stem_sets")
    suspend fun getAll(): List<StemSet>

    @Query("SELECT * FROM stem_sets WHERE dirDocUri = :dirDocUri LIMIT 1")
    suspend fun findByDirDocUri(dirDocUri: String): StemSet?

    @Upsert
    suspend fun upsert(stemSet: StemSet): Long

    @Query("DELETE FROM stem_sets WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
