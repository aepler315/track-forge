package dev.trackforge.player.core.data.folders

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Song

/** Folder-tree helpers for browse (folder-row-reconciliation). */
object FolderTree {
    /**
     * Folders that hold at least one of [songs] directly or in a descendant. Rows kept only for
     * their rules or for missing songs (§5 reconciliation keeps them) are hidden from browse.
     */
    fun populated(folders: List<Folder>, songs: List<Song>): List<Folder> {
        val byId = folders.associateBy { it.id }
        val keep = HashSet<Long>()
        for (song in songs) {
            var cursor = byId[song.folderId]
            while (cursor != null && keep.add(cursor.id)) cursor = cursor.parentId?.let(byId::get)
        }
        return folders.filter { it.id in keep }
    }
}
