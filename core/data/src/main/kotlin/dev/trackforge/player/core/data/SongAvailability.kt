package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.Song

/**
 * §5 [R5-05] / [R5-20]: whether a library song can be opened right now.
 *
 * A song of an enabled root whose availability is PERMISSION_LOST or UNMOUNTED stays in browse
 * (its rows are unchanged, R5-05) but renders greyed and is skipped at prepare with a toast,
 * like a missing song. The root is the song's identity root, else its folder's root (rows whose
 * identity is unresolved), matching `SONG_ROOT_ENABLED`. Disabled roots are not "unavailable":
 * their songs are hidden altogether.
 */
object SongAvailability {

    /** Ids of enabled roots that cannot be reached (Access lost / Unmounted). */
    fun unavailableRootIds(roots: List<Root>): Set<Long> =
        roots.filter { it.enabled && !it.removed && it.availability != RootAvailability.OK }
            .mapTo(HashSet()) { it.id }

    /** The root a song belongs to: identity root, else its folder's root. */
    fun rootIdOf(song: Song, folderRoots: Map<Long, Long>): Long? = song.rootId ?: folderRoots[song.folderId]

    fun folderRoots(folders: List<Folder>): Map<Long, Long> = folders.associate { it.id to it.rootId }

    fun isRootUnavailable(song: Song, unavailableRoots: Set<Long>, folderRoots: Map<Long, Long> = emptyMap()): Boolean {
        if (unavailableRoots.isEmpty()) return false
        val rootId = rootIdOf(song, folderRoots) ?: return false
        return rootId in unavailableRoots
    }

    /** Ids among [songs] that render greyed (unreachable root). */
    fun unavailableSongIds(songs: List<Song>, unavailableRoots: Set<Long>, folders: List<Folder>): Set<Long> {
        if (unavailableRoots.isEmpty()) return emptySet()
        val folderRoots = folderRoots(folders)
        return songs.filter { isRootUnavailable(it, unavailableRoots, folderRoots) }.mapTo(HashSet()) { it.id }
    }

    /** Why [song] cannot be prepared, or null when it can (§5 R5-05 / R5-20 prepare skip). */
    fun unplayableReason(song: Song, unavailableRoots: Set<Long>, folderRoots: Map<Long, Long> = emptyMap()): Reason? = when {
        song.missing || song.excluded -> Reason.MISSING
        isRootUnavailable(song, unavailableRoots, folderRoots) -> Reason.ROOT_UNAVAILABLE
        else -> null
    }

    enum class Reason { MISSING, ROOT_UNAVAILABLE }
}
