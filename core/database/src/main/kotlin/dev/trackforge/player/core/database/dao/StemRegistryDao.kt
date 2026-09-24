package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.StemRegistryEntry
import kotlinx.coroutines.flow.Flow

@Dao
interface StemRegistryDao {
    @Query("SELECT * FROM stem_registry ORDER BY sortOrder")
    fun observeAll(): Flow<List<StemRegistryEntry>>

    @Upsert
    suspend fun upsertAll(entries: List<StemRegistryEntry>)
}
