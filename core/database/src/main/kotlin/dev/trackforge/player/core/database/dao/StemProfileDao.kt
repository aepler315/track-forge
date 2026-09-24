package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.StemProfile
import kotlinx.coroutines.flow.Flow

@Dao
interface StemProfileDao {
    @Query("SELECT * FROM stem_profiles ORDER BY name")
    fun observeAll(): Flow<List<StemProfile>>

    @Query("SELECT * FROM stem_profiles ORDER BY name")
    suspend fun getAll(): List<StemProfile>

    @Query("SELECT * FROM stem_profiles WHERE id = :id")
    suspend fun get(id: Long): StemProfile?

    @Upsert
    suspend fun upsert(profile: StemProfile): Long

    @Query("DELETE FROM stem_profiles WHERE id = :id")
    suspend fun delete(id: Long)
}
