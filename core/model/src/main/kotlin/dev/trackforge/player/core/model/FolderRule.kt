package dev.trackforge.player.core.model

import androidx.room.Entity

/**
 * §4 `folder_rules`: the user's folder flags, tag mask and compilation mode, keyed by the root's
 * portable [rootKey] and the folder's [relPath] rather than by the scanner-maintained `folders`
 * row id. Rules therefore survive folder-row regeneration and root re-add (§5 [R5-21]).
 *
 * [tagMask] is a JSON object of per-field enables (`{"GENRE":false}`); null = inherit. A null
 * [compilationMode] means "follow the §19.1 Default compilation display" (stored AUTO → null).
 */
@Entity(tableName = "folder_rules", primaryKeys = ["rootKey", "relPath"])
data class FolderRule(
    val rootKey: String,
    val relPath: String,
    /** Bitmask of [FolderFlag]. */
    val flags: Int = 0,
    /** Bitmask of which [flags] bits apply recursively. */
    val flagsRecursive: Int = 0,
    val tagMask: String? = null,
    val compilationMode: CompilationMode? = null,
) {
    /** True when the rule carries nothing beyond the defaults (no row needs to be stored). */
    val isDefault: Boolean
        get() = flags == 0 && flagsRecursive == 0 && tagMask == null && compilationMode == null
}
