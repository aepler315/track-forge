package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * §4 / §15: original tag block stored once before the first editor write.
 * Restorable from the tag editor. [originalTagBlob] is the encoded tag-fields snapshot
 * (raw TagLib bytes land when that writer is vendored).
 */
@Entity(tableName = "tag_backups")
data class TagBackup(
    @PrimaryKey val songId: Long,
    val originalTagBlob: ByteArray,
    val createdAt: Long = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TagBackup) return false
        return songId == other.songId &&
            createdAt == other.createdAt &&
            originalTagBlob.contentEquals(other.originalTagBlob)
    }

    override fun hashCode(): Int {
        var result = songId.hashCode()
        result = 31 * result + originalTagBlob.contentHashCode()
        result = 31 * result + createdAt.hashCode()
        return result
    }
}
