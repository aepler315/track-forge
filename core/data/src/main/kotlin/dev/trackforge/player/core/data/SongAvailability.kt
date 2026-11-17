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

    /** Roots whose songs cannot be opened at prepare (§5 R5-05, R5-21): see [BlockedRoots]. */
    fun blockedRoots(roots: List<Root>): BlockedRoots = BlockedRoots(
        unavailable = unavailableRootIds(roots),
        removed = roots.filter { it.removed }.mapTo(HashSet()) { it.id },
    )

    /**
     * Why [song] cannot be prepared, or null when it can (§5 R5-05 / R5-19 / R5-20 / R5-21
     * prepare skip). Order: a rule-excluded row reads EXCLUDED even when it is also flagged
     * missing (the rule is the reason it is hidden), then MISSING, then a removed root, then an
     * unreachable one.
     */
    fun unplayableReason(song: Song, blocked: BlockedRoots, folderRoots: Map<Long, Long> = emptyMap()): Reason? {
        if (song.excluded) return Reason.EXCLUDED
        if (song.missing) return Reason.MISSING
        if (blocked.isEmpty) return null
        val rootId = rootIdOf(song, folderRoots) ?: return null
        return when (rootId) {
            in blocked.removed -> Reason.ROOT_REMOVED
            in blocked.unavailable -> Reason.ROOT_UNAVAILABLE
            else -> null
        }
    }

    /** [unplayableReason] with only unreachable roots known (no removed roots). */
    fun unplayableReason(song: Song, unavailableRoots: Set<Long>, folderRoots: Map<Long, Long> = emptyMap()): Reason? =
        unplayableReason(song, BlockedRoots(unavailable = unavailableRoots), folderRoots)

    /** The toast / error clause for [reason] ("Skipped \"X\": <clause>."). */
    fun noticeClause(reason: Reason): String = when (reason) {
        Reason.MISSING -> "the file is missing"
        Reason.EXCLUDED -> "a scanner rule excludes it"
        Reason.ROOT_UNAVAILABLE -> "its storage is not available"
        Reason.ROOT_REMOVED -> "its music folder was removed"
    }

    /** Engine error text when nothing playable is left (§3.4). */
    fun engineErrorText(reason: Reason): String = when (reason) {
        Reason.MISSING -> "Audio document is missing"
        Reason.EXCLUDED -> "Audio document is excluded by a scanner rule"
        Reason.ROOT_UNAVAILABLE -> "Storage is not available"
        Reason.ROOT_REMOVED -> "Music folder was removed"
    }

    enum class Reason { MISSING, EXCLUDED, ROOT_UNAVAILABLE, ROOT_REMOVED }
}

/**
 * Roots whose songs are skipped at prepare: [unavailable] = enabled roots that cannot be reached
 * (greyed in browse, R5-05); [removed] = roots the user removed (R5-21). Removed roots' songs are
 * hidden from browse but can still sit in the queue or a playlist; their grant may already be
 * released, so they are skipped with a toast instead of failing in the engine.
 */
data class BlockedRoots(
    val unavailable: Set<Long> = emptySet(),
    val removed: Set<Long> = emptySet(),
) {
    val isEmpty: Boolean get() = unavailable.isEmpty() && removed.isEmpty()

    /** Every blocked root id. */
    val all: Set<Long> get() = if (removed.isEmpty()) unavailable else unavailable + removed
}
