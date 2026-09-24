package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.trackforge.player.core.model.TagBackup

@Dao
interface TagBackupDao {
    /** IGNORE so a later save never overwrites the original block (§15 written once). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(backup: TagBackup): Long

    @Query("SELECT * FROM tag_backups WHERE songId = :songId")
    suspend fun get(songId: Long): TagBackup?
}
