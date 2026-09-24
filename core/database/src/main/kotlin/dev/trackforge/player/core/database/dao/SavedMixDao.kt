package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.SavedMix
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedMixDao {
    @Query("SELECT * FROM saved_mixes WHERE songId = :songId")
    fun observe(songId: Long): Flow<SavedMix?>

    @Query("SELECT * FROM saved_mixes WHERE songId = :songId")
    suspend fun get(songId: Long): SavedMix?

    @Upsert
    suspend fun upsert(mix: SavedMix)

    @Query("DELETE FROM saved_mixes WHERE songId = :songId")
    suspend fun delete(songId: Long)
}
