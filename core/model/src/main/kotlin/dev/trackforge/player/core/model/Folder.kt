package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A directory within a [Root]'s tree (§4). [flags] are inherited by children only where
 * [flagsRecursive] opts a given bit in; [disabledTagFields] has no such opt-in and is always
 * cumulative down the tree (a mask set on an album/artist folder is meant to cover every track
 * underneath it) — see `FolderScanner.effectiveDisabledTagFields`.
 */
@Entity(
    tableName = "folders",
    indices = [Index(value = ["rootId", "relPath"], unique = true), Index("parentId"), Index("effectiveFlags")],
)
data class Folder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rootId: Long,
    val relPath: String,
    val parentId: Long? = null,
    /** Bitmask of [FolderFlag]; use [hasFlag]/[withFlag]. */
    val flags: Int = 0,
    /** Bitmask of which [flags] bits apply recursively to descendants. */
    val flagsRecursive: Int = 0,
    /** Tag fields disabled by this folder's mask (and unconditionally inherited by its descendants); empty = all fields enabled (§5/§19.1 default). */
    val disabledTagFields: Set<TagMaskField> = emptySet(),
    val compilationMode: CompilationMode = CompilationMode.AUTO,
    /**
     * §4 [R4-03] / §18.10 [R18.10-03]: [flags] plus everything inherited from recursive ancestors
     * ([EffectiveFlags]), materialised so queries can join on it. Derived; never edit it directly.
     */
    val effectiveFlags: Int = 0,
)
