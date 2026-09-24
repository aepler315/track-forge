package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Variant
import kotlinx.coroutines.flow.Flow

@Dao
interface VariantDao {
    @Query("SELECT * FROM variants WHERE songId = :songId")
    fun observeBySong(songId: Long): Flow<List<Variant>>

    @Query("SELECT * FROM variants WHERE songId = :songId")
    suspend fun getBySong(songId: Long): List<Variant>

    @Query("SELECT * FROM variants WHERE docUri = :docUri LIMIT 1")
    suspend fun findByDocUri(docUri: String): Variant?

    @Upsert
    suspend fun upsert(variant: Variant)

    @Query("DELETE FROM variants WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
