package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * §4 / §15: the original tags of a song, stored once before its first editor write. The payload is
 * a file; this row is its metadata. [rootId], [relPath], [fileSize] and [fileMtime] are the file's
 * identity at backup time.
 */
@Entity(tableName = "tag_backups", indices = [Index("songId"), Index(value = ["rootId", "relPath"])])
data class TagBackup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Null (with [relPath]) when the song's identity was unresolved, or the song no longer existed. */
    val rootId: Long?,
    val relPath: String?,
    val fileSize: Long,
    val fileMtime: Long,
    val songId: Long?,
    /** Relative to `noBackupFilesDir`: `tag-backups/<uuid>.bin`. */
    val blobPath: String,
    val sha256: String,
    val sizeBytes: Long,
    val createdAt: Long = 0,
)
