package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.FolderRule

/** §4 `folder_rules`: path-keyed folder rules that survive folder-row regeneration and root re-add. */
@Dao
interface FolderRuleDao {
    @Query("SELECT * FROM folder_rules WHERE rootKey = :rootKey")
    suspend fun getByRootKey(rootKey: String): List<FolderRule>

    @Query("SELECT * FROM folder_rules WHERE rootKey = :rootKey AND relPath = :relPath LIMIT 1")
    suspend fun get(rootKey: String, relPath: String): FolderRule?

    @Query("SELECT * FROM folder_rules")
    suspend fun getAll(): List<FolderRule>

    @Upsert
    suspend fun upsert(rule: FolderRule)

    @Query("DELETE FROM folder_rules WHERE rootKey = :rootKey AND relPath = :relPath")
    suspend fun delete(rootKey: String, relPath: String)
}
