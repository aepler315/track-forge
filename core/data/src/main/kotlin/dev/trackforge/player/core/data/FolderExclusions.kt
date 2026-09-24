package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.hasFlag

/**
 * Folders excluded under [flag] (§4/§5 flag matrix semantics, shared by search's EXCL_SEARCH and
 * stats' EXCL_STATS): a folder is excluded if it carries the flag itself, or any ancestor carries
 * it with the matching recursive bit set. Evaluated at query/write time so flag changes take
 * effect immediately with no reindex or backfill.
 */
internal fun excludedFolderIds(folders: List<Folder>, flag: FolderFlag): Set<Long> {
    val byId = folders.associateBy { it.id }
    return folders.filter { folder ->
        if (folder.flags.hasFlag(flag)) return@filter true
        var parent = folder.parentId?.let(byId::get)
        while (parent != null) {
            if (parent.flags.hasFlag(flag) && parent.flagsRecursive.hasFlag(flag)) return@filter true
            parent = parent.parentId?.let(byId::get)
        }
        false
    }.map { it.id }.toSet()
}
