package dev.trackforge.player.core.data.folders

import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootKeys
import dev.trackforge.player.core.model.RootType
import java.net.URLDecoder

/**
 * §19.1 Music roots list-editor: add/remove/reorder SAF trees, per-root enable, per-root watch.
 * Persistence is [dev.trackforge.player.core.data.LibraryRepository]; this object only shapes edits.
 */
object MusicRoots {

    fun typeLabel(type: RootType): String = when (type) {
        RootType.MAIN -> "Main"
        RootType.INSTRUMENTAL -> "Instrumentals"
        RootType.STEMS -> "Stems"
    }

    /** Last path segment of a SAF tree / file URI, percent-decoded. */
    fun displayLabel(treeUri: String): String {
        if (treeUri.isBlank()) return "(unset)"
        PlexUris.parse(treeUri)?.let { return it.path.substringAfterLast('/').ifBlank { "Plex" } }
        val decoded = runCatching {
            URLDecoder.decode(treeUri.replace("+", "%2B"), Charsets.UTF_8.name())
        }.getOrDefault(treeUri)
        val last = decoded.trimEnd('/').substringAfterLast('/').substringAfterLast(':')
        return last.ifBlank { treeUri }
    }

    /** Second line of a root row: the URI, or where a Plex folder is on the server (BN-460). */
    fun displayLocation(treeUri: String): String =
        PlexUris.parse(treeUri)?.let { "Plex server: ${it.path}" } ?: treeUri

    fun reindex(roots: List<Root>): List<Root> =
        roots.mapIndexed { index, root -> root.copy(sortOrder = index) }

    fun move(roots: List<Root>, from: Int, to: Int): List<Root> {
        if (from !in roots.indices || to !in roots.indices || from == to) return roots
        val next = roots.toMutableList()
        next.add(to, next.removeAt(from))
        return reindex(next)
    }

    fun setEnabled(roots: List<Root>, id: Long, enabled: Boolean): List<Root> =
        roots.map { if (it.id == id) it.copy(enabled = enabled) else it }

    fun setWatch(roots: List<Root>, id: Long, watch: Boolean): List<Root> =
        roots.map { if (it.id == id) it.copy(watch = watch) else it }

    fun setType(roots: List<Root>, id: Long, type: RootType): List<Root> =
        roots.map { if (it.id == id) it.copy(type = type) else it }

    /** Drops [id], densifies sortOrder, and clears [Root.mappedMainRootId] that pointed at it. */
    fun remove(roots: List<Root>, id: Long): List<Root> =
        reindex(
            roots.filterNot { it.id == id }.map { root ->
                if (root.mappedMainRootId == id) root.copy(mappedMainRootId = null) else root
            },
        )

    /** A new root at the end of the list, keyed by its §4 rootKey ([RootKeys.derive]). */
    fun append(roots: List<Root>, treeUri: String, type: RootType): Root {
        val identity = RootKeys.derive(treeUri)
        return Root(
            type = type,
            treeUri = treeUri,
            sortOrder = roots.size,
            rootKey = identity?.rootKey,
            volumeUuid = identity?.volumeUuid,
        )
    }
}
