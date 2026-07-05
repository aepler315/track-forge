package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A directory within a [Root]'s tree (§4). Flags/tag-mask are inherited by children unless overridden (recursive bit). */
@Entity(tableName = "folders")
data class Folder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rootId: Long,
    val relPath: String,
    val parentId: Long? = null,
    /** Bitmask of [FolderFlag]; use [hasFlag]/[withFlag]. */
    val flags: Int = 0,
    /** Bitmask of which [flags] bits apply recursively to descendants. */
    val flagsRecursive: Int = 0,
    /** Tag fields disabled by this folder's mask; empty = all fields enabled (§5/§19.1 default). */
    val disabledTagFields: Set<TagMaskField> = emptySet(),
    val compilationMode: CompilationMode = CompilationMode.AUTO,
)
