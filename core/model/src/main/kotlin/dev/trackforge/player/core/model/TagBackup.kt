package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * §4 / §15 tag backup metadata (v13). The original tag block is a file written once before the
 * first editor write to that file: [blobPath] is relative to `noBackupFilesDir`
 * (`tag-backups/<uuid>.bin`), so the row holds metadata only. The file identity at backup time is
 * ([rootId], [relPath], [fileSize], [fileMtime]); [songId] is a plain reference (no foreign key,
 * [R4-02]). [rootId]/[relPath] are null when the song had no resolved identity.
 */
@Entity(
    tableName = "tag_backups",
    indices = [Index("songId"), Index(value = ["rootId", "relPath"])],
)
data class TagBackup(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rootId: Long?,
    val relPath: String?,
    val fileSize: Long,
    val fileMtime: Long,
    val songId: Long?,
    val blobPath: String,
    /** Lowercase hex SHA-256 of the blob file's bytes. */
    val sha256: String,
    val sizeBytes: Long,
    val createdAt: Long,
)
