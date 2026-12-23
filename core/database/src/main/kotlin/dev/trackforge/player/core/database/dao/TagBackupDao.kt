package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.trackforge.player.core.model.TagBackup

/** §15 tag backup metadata; `TagBackupStore` (`:core:data`) owns the payload files. */
@Dao
interface TagBackupDao {
    @Insert
    suspend fun insert(backup: TagBackup): Long

    /** The song's original (oldest) backup. */
    @Query("SELECT * FROM tag_backups WHERE songId = :songId ORDER BY id LIMIT 1")
    suspend fun getForSong(songId: Long): TagBackup?
}
