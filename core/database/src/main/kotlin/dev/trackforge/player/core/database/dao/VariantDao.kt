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

    /**
     * Variants usable for playback: excludes those whose (INSTRUMENTAL) root exists and is
     * disabled (§19.1 per-root enable). Unresolved rootId stays usable.
     */
    @Query(
        "SELECT * FROM variants WHERE songId = :songId " +
            "AND NOT EXISTS (SELECT 1 FROM roots r WHERE r.id = variants.rootId AND r.enabled = 0)",
    )
    suspend fun getPlayableBySong(songId: Long): List<Variant>

    @Query("SELECT * FROM variants")
    suspend fun getAll(): List<Variant>

    /** Matched instrumentals (§18.0 Setup completion card, BN-214). */
    @Query("SELECT COUNT(*) FROM variants")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM variants WHERE docUri = :docUri LIMIT 1")
    suspend fun findByDocUri(docUri: String): Variant?

    @Upsert
    suspend fun upsert(variant: Variant)

    /** §5 R5-10: records the quick-diff identity of an unchanged file without a tag read (pre-v11 rows). */
    @Query("UPDATE variants SET fileSize = :fileSize, fileMtime = :fileMtime WHERE songId = :songId AND type = :type")
    suspend fun setFileStat(songId: Long, type: dev.trackforge.player.core.model.VariantType, fileSize: Long, fileMtime: Long)

    @Query("DELETE FROM variants WHERE songId = :songId")
    suspend fun deleteBySong(songId: Long)
}
