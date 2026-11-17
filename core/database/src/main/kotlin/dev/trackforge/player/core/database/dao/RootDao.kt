package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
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

    /**
     * §5 R5-04: targeted availability write (never a whole-row upsert, which would race a
     * concurrent Music roots edit).
     */
    @Query("UPDATE roots SET availability = :availability WHERE id = :id")
    suspend fun setAvailability(id: Long, availability: RootAvailability)

    /** §4 lastSeenAt: the root enumerated successfully at [seenAt]. */
    @Query("UPDATE roots SET availability = 'OK', lastSeenAt = :seenAt WHERE id = :id")
    suspend fun markEnumerated(id: Long, seenAt: Long)

    /** §5 R5-21 soft-disable / re-enable. */
    @Query("UPDATE roots SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    /** §5 R5-21 Remove: soft-disable and hide from the Music roots list (BN-066). */
    @Query("UPDATE roots SET enabled = 0, removed = 1 WHERE id = :id")
    suspend fun markRemoved(id: Long)

    @Query("SELECT MAX(lastSeenAt) FROM roots WHERE enabled = 1")
    suspend fun lastEnumeratedAt(): Long?

    @Delete
    suspend fun delete(root: Root)

    @Query("DELETE FROM roots WHERE id = :id")
    suspend fun deleteById(id: Long)
}
