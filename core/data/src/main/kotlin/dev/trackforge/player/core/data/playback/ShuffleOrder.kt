package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.data.excludedFolderIds
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import kotlin.random.Random

/**
 * §9 shuffle: songs / album-blocks / artist-blocks / within-context, plus the EXCL_SHUFFLE
 * exclusion rule (global/auto-continue pools skip those folders; explicit in-folder shuffle does not).
 */
object ShuffleOrder {

    fun parseMode(raw: String): ShuffleMode = when (raw) {
        "album_blocks" -> ShuffleMode.ALBUM_BLOCKS
        "artist_blocks" -> ShuffleMode.ARTIST_BLOCKS
        // R9-06: "within context" merged into Songs; a stored within_context reads as Songs.
        else -> ShuffleMode.SONGS
    }

    fun encodeMode(mode: ShuffleMode): String = when (mode) {
        ShuffleMode.ALBUM_BLOCKS -> "album_blocks"
        ShuffleMode.ARTIST_BLOCKS -> "artist_blocks"
        ShuffleMode.SONGS, ShuffleMode.WITHIN_CONTEXT, ShuffleMode.OFF -> "songs"
    }

    fun withoutExcluded(
        songs: List<Song>,
        folders: List<Folder>,
        honorExclusions: Boolean,
    ): List<Song> {
        if (!honorExclusions) return songs
        val excluded = excludedFolderIds(folders, FolderFlag.EXCL_SHUFFLE)
        return songs.filter { it.folderId !in excluded }
    }

    fun orderIds(
        ids: List<Long>,
        songs: List<Song>,
        mode: ShuffleMode,
        random: Random = Random.Default,
        recentIds: List<Long> = emptyList(),
        antiRepeatWindow: Int = 32,
    ): List<Long> {
        if (ids.size <= 1) return ids
        val byId = songs.associateBy { it.id }
        val orderedSongs = ids.map { id -> byId[id] }
        val shuffled = when (mode) {
            ShuffleMode.OFF -> ids
            ShuffleMode.ALBUM_BLOCKS -> shuffleGroups(orderedSongs, ids, random) { song, id ->
                song?.let { LibraryBrowse.albumKey(it) }?.let { "${it.folderId}/${it.title}" }
                    ?: "song:$id"
            }
            ShuffleMode.ARTIST_BLOCKS -> shuffleGroups(orderedSongs, ids, random) { song, id ->
                song?.let { LibraryBrowse.displayArtist(it) } ?: "song:$id"
            }
            ShuffleMode.SONGS, ShuffleMode.WITHIN_CONTEXT -> ids.shuffled(random)
        }
        if (mode == ShuffleMode.OFF) return shuffled
        return avoidRecent(shuffled, recentIds, antiRepeatWindow)
    }

    private fun shuffleGroups(
        songs: List<Song?>,
        ids: List<Long>,
        random: Random,
        keyOf: (Song?, Long) -> String,
    ): List<Long> {
        val groups = LinkedHashMap<String, MutableList<Long>>()
        for (i in ids.indices) {
            val id = ids[i]
            val key = keyOf(songs[i], id)
            groups.getOrPut(key) { mutableListOf() }.add(id)
        }
        return groups.keys.shuffled(random).flatMap { groups.getValue(it) }
    }

    /**
     * §9 R9-08 anti-repeat as a stable partition: ids outside the window keep their shuffled
     * order and come first; ids inside it follow, least recently played first, so a recent song
     * only comes back when nothing else is left. [recentIds] is oldest → newest. The effective
     * window is min(window, pool − 1); 0 disables.
     */
    fun avoidRecent(ids: List<Long>, recentIds: List<Long>, window: Int): List<Long> {
        val effective = effectiveWindow(window, ids.size)
        if (effective <= 0 || recentIds.isEmpty() || ids.size <= 1) return ids
        val recent = recentIds.takeLast(effective)
        // Rank = recency of last play; later index = more recent.
        val rank = HashMap<Long, Int>(recent.size)
        recent.forEachIndexed { index, id -> rank[id] = index }
        val (inWindow, fresh) = ids.partition { it in rank }
        if (inWindow.isEmpty()) return ids
        return fresh + inWindow.sortedBy { rank.getValue(it) }
    }

    /** R9-08: effective window = min(window, pool − 1), never negative. */
    fun effectiveWindow(window: Int, poolSize: Int): Int =
        minOf(window.coerceIn(0, MAX_ANTI_REPEAT), (poolSize - 1).coerceAtLeast(0))

    /**
     * Deterministic permutation of [ids] for a context shuffle seed (§9.4 context shuffle seed):
     * the same seed always yields the same order, so auto-continue order survives process death.
     */
    fun seededOrder(ids: List<Long>, songs: List<Song>, mode: ShuffleMode, seed: Long): List<Long> =
        orderIds(ids, songs, mode, Random(seed), recentIds = emptyList(), antiRepeatWindow = 0)

    const val MAX_ANTI_REPEAT = 500
}
