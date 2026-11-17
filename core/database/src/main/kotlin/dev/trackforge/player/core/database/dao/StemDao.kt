package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.Stem
import kotlinx.coroutines.flow.Flow

@Dao
interface StemDao {
    @Query("SELECT * FROM stems WHERE stemSetId = :stemSetId ORDER BY fileOrder")
    fun observeByStemSet(stemSetId: Long): Flow<List<Stem>>

    @Query("SELECT * FROM stems WHERE stemSetId = :stemSetId ORDER BY fileOrder")
    suspend fun getByStemSet(stemSetId: Long): List<Stem>

    @Query("SELECT * FROM stems")
    suspend fun getAll(): List<Stem>

    @Upsert
    suspend fun upsertAll(stems: List<Stem>): List<Long>

    /** §5 R5-10: records the quick-diff identity of an unchanged stem without a tag read (pre-v11 rows). */
    @Query("UPDATE stems SET fileSize = :fileSize, fileMtime = :fileMtime WHERE id = :id")
    suspend fun setFileStat(id: Long, fileSize: Long, fileMtime: Long)

    @Query("DELETE FROM stems WHERE stemSetId = :stemSetId")
    suspend fun deleteByStemSet(stemSetId: Long)
}
