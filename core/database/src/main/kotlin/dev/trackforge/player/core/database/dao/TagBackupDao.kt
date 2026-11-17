package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.trackforge.player.core.model.TagBackup

/** §4 / §15 tag backup metadata (v13: the blob is a file, see `TagBackupFiles`). */
@Dao
interface TagBackupDao {
    @Insert
    suspend fun insert(backup: TagBackup): Long

    /** The original (oldest) backup of [songId]: §15 written once, before the first write. */
    @Query("SELECT * FROM tag_backups WHERE songId = :songId ORDER BY createdAt, id LIMIT 1")
    suspend fun get(songId: Long): TagBackup?

    /** The original backup of the file at (rootId, relPath), whichever songId it was taken under. */
    @Query("SELECT * FROM tag_backups WHERE rootId = :rootId AND relPath = :relPath ORDER BY createdAt, id LIMIT 1")
    suspend fun getByIdentity(rootId: Long, relPath: String): TagBackup?

    @Query("SELECT * FROM tag_backups ORDER BY id")
    suspend fun getAll(): List<TagBackup>

    @Query("DELETE FROM tag_backups WHERE id = :id")
    suspend fun delete(id: Long)
}
