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
        "within_context" -> ShuffleMode.WITHIN_CONTEXT
        else -> ShuffleMode.SONGS
    }

    fun encodeMode(mode: ShuffleMode): String = when (mode) {
        ShuffleMode.ALBUM_BLOCKS -> "album_blocks"
        ShuffleMode.ARTIST_BLOCKS -> "artist_blocks"
        ShuffleMode.WITHIN_CONTEXT -> "within_context"
        ShuffleMode.SONGS, ShuffleMode.OFF -> "songs"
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

    private fun avoidRecent(ids: List<Long>, recentIds: List<Long>, window: Int): List<Long> {
        if (window <= 0 || recentIds.isEmpty() || ids.size <= 1) return ids
        val banned = recentIds.takeLast(window).toSet()
        val idx = ids.indexOfFirst { it !in banned }
        if (idx <= 0) return ids
        return ids.drop(idx) + ids.take(idx)
    }
}
