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

    /** Matched stem sets (§18.0 Setup completion card, BN-214). */
    @Query("SELECT COUNT(*) FROM stem_sets")
    fun observeCount(): Flow<Int>

    /** The song's stem set unless its (STEMS) root exists and is disabled (§19.1 per-root enable). */
    @Query(
        "SELECT * FROM stem_sets WHERE songId = :songId " +
            "AND NOT EXISTS (SELECT 1 FROM roots r WHERE r.id = stem_sets.rootId AND r.enabled = 0) LIMIT 1",
    )
    suspend fun getPlayableBySong(songId: Long): StemSet?

    @Query("SELECT * FROM stem_sets")
    suspend fun getAll(): List<StemSet>

    @Query("SELECT * FROM stem_sets WHERE dirDocUri = :dirDocUri LIMIT 1")
    suspend fun findByDirDocUri(dirDocUri: String): StemSet?

    @Upsert
    suspend fun upsert(stemSet: StemSet): Long

    @Query("DELETE FROM stem_sets WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
