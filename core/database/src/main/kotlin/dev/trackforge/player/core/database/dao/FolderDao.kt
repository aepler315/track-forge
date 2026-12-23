package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.trackforge.player.core.model.EffectiveFlags
import dev.trackforge.player.core.model.EffectiveFlags.toFlagNode
import dev.trackforge.player.core.model.Folder
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders WHERE rootId = :rootId")
    fun observeByRoot(rootId: Long): Flow<List<Folder>>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun getById(id: Long): Folder?

    @Query("SELECT * FROM folders WHERE rootId = :rootId AND relPath = :relPath LIMIT 1")
    suspend fun findByRelPath(rootId: Long, relPath: String): Folder?

    @Query("SELECT * FROM folders")
    fun observeAll(): Flow<List<Folder>>

    @Query("SELECT * FROM folders")
    suspend fun getAll(): List<Folder>

    @Upsert
    suspend fun upsert(folder: Folder): Long

    @Query("SELECT * FROM folders WHERE rootId = :rootId")
    suspend fun getByRoot(rootId: Long): List<Folder>

    @Query("UPDATE folders SET effectiveFlags = :effectiveFlags WHERE id = :id")
    suspend fun setEffectiveFlags(id: Long, effectiveFlags: Int)

    /** §18.10 [R18.10-03]: re-materialises `effectiveFlags` across a root after a flag change. */
    @Transaction
    suspend fun refreshEffectiveFlags(rootId: Long) {
        val folders = getByRoot(rootId)
        val effective = EffectiveFlags.resolveAll(folders.map { it.toFlagNode() })
        for (folder in folders) {
            val flags = effective.getValue(folder.id)
            if (flags != folder.effectiveFlags) setEffectiveFlags(folder.id, flags)
        }
    }

    /** Stores an edited [folder] and what its flags imply for its descendants, atomically. */
    @Transaction
    suspend fun updateRules(folder: Folder) {
        upsert(folder)
        refreshEffectiveFlags(folder.rootId)
    }

    @Query("DELETE FROM folders WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM folders WHERE rootId = :rootId")
    suspend fun deleteByRoot(rootId: Long)
}
