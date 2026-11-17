package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Root
import kotlinx.coroutines.flow.Flow

@Dao
interface RootDao {
    @Query("SELECT * FROM roots ORDER BY sortOrder")
    fun observeAll(): Flow<List<Root>>

    @Query("SELECT * FROM roots WHERE enabled = 1 ORDER BY sortOrder")
    suspend fun getAllEnabled(): List<Root>

    @Query("SELECT * FROM roots ORDER BY sortOrder")
    suspend fun getAll(): List<Root>

    @Query("SELECT * FROM roots WHERE id = :id")
    suspend fun getById(id: Long): Root?

    @Query("SELECT * FROM roots WHERE rootKey = :rootKey LIMIT 1")
    suspend fun findByRootKey(rootKey: String): Root?

    @Upsert
    suspend fun upsert(root: Root): Long

    @Delete
    suspend fun delete(root: Root)

    @Query("DELETE FROM roots WHERE id = :id")
    suspend fun deleteById(id: Long)
}
