package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Song

/**
 * §9 playback context: album / artist / folder / playlist / search / all-songs.
 * [contextId] encoding is type-specific; auto-continue walks [pool] after the current song.
 */
object PlaybackContext {
    const val ALL_SONGS = "all-songs"
    const val ALBUM = "album"
    const val ARTIST = "artist"
    const val FOLDER = "folder"
    const val PLAYLIST = "playlist"
    const val SEARCH = "search"
    const val LIST = "list"

    /** Empty / missing means default-on. */
    fun isOn(raw: String): Boolean = raw != "false"

    fun encodeAlbum(key: AlbumKey): String = "${key.folderId}\u0001${key.title}"

    fun parseAlbum(id: String): AlbumKey? {
        val sep = id.indexOf('\u0001')
        if (sep <= 0) return null
        val folderId = id.substring(0, sep).toLongOrNull() ?: return null
        val title = id.substring(sep + 1)
        if (title.isEmpty()) return null
        return AlbumKey(folderId = folderId, title = title)
    }

    fun encodeList(ids: List<Long>): String = ids.joinToString(",")

    fun parseList(raw: String): List<Long> =
        raw.split(',').mapNotNull { it.trim().toLongOrNull() }.filter { it > 0L }

    /** §18.4 NP header: "Playing from <context>". */
    fun playingFromLabel(type: String?, id: String, fallbackAlbum: String? = null): String {
        val album = fallbackAlbum?.trim()?.takeIf { it.isNotEmpty() }
        val detail = when (type) {
            ALBUM -> parseAlbum(id)?.title ?: album ?: "Unknown album"
            ARTIST -> id.trim().ifEmpty { "Unknown artist" }
            FOLDER -> "Folder"
            PLAYLIST -> "Playlist"
            SEARCH -> "Search"
            ALL_SONGS -> "All songs"
            LIST -> "Queue"
            else -> album ?: "Queue"
        }
        return "Playing from $detail"
    }

    /** Library tab route matching MainActivity destinations. */
    fun libraryTab(type: String?): String = when (type) {
        ALBUM -> "albums"
        ARTIST -> "artists"
        FOLDER -> "folders"
        PLAYLIST -> "playlists"
        SEARCH, ALL_SONGS -> "songs"
        LIST -> "queue"
        else -> "songs"
    }

    fun nextId(orderedIds: List<Long>, currentId: Long): Long? {
        val index = orderedIds.indexOf(currentId)
        if (index < 0) return orderedIds.firstOrNull()
        return orderedIds.getOrNull(index + 1)
    }

    /**
     * R9-10 exclusion rule (MUST): EXCL_SHUFFLE applies only to broad, library-wide pools —
     * all-songs and search results. Explicitly opened folders, albums, artists, playlists and
     * ad-hoc lists are never filtered, including auto-continue into them.
     */
    fun honorsShuffleExclusions(type: String?): Boolean = type == ALL_SONGS || type == SEARCH

    /** List-backed contexts whose id is (or stands for) an explicit id list. */
    fun isListBacked(type: String?): Boolean = type == LIST || type == SEARCH || type == PLAYLIST

    /**
     * Bounded stand-in for a list context id (§9.4 "never the expanded list", §14 play-event
     * context): `h:<count>:<fnv64 hex>`. The expanded list lives in the context store.
     */
    fun compactListId(ids: List<Long>): String {
        var hash = FNV_OFFSET
        for (id in ids) {
            var v = id
            repeat(8) {
                hash = (hash xor (v and 0xFF)) * FNV_PRIME
                v = v ushr 8
            }
        }
        return "$COMPACT_PREFIX${ids.size}:${java.lang.Long.toHexString(hash)}"
    }

    fun isCompactListId(id: String?): Boolean = id != null && id.startsWith(COMPACT_PREFIX)

    /** Upper bound for any stored context id (album titles/artist names included). */
    const val MAX_CONTEXT_ID_LENGTH = 256

    fun pool(
        type: String,
        id: String,
        songs: List<Song>,
        folders: List<Folder>,
        listIds: List<Long>? = null,
        honorExclusions: Boolean = honorsShuffleExclusions(type),
    ): List<Long> {
        val allowed = ShuffleOrder.withoutExcluded(songs, folders, honorExclusions = honorExclusions)
        return when (type) {
            ALL_SONGS -> LibraryBrowse.orderedTracks(allowed).map { it.id }
            ALBUM -> {
                val key = parseAlbum(id) ?: return emptyList()
                LibraryBrowse.albumPage(allowed, key, folders)?.songIds.orEmpty()
            }
            ARTIST -> LibraryBrowse.artistPage(allowed, id, folders).allSongIds
            FOLDER -> {
                val folderId = id.toLongOrNull() ?: return emptyList()
                folderPool(folderId, allowed, folders)
            }
            LIST, SEARCH, PLAYLIST -> {
                val allowedIds = allowed.map { it.id }.toHashSet()
                (listIds ?: parseList(id)).filter { it in allowedIds }
            }
            else -> emptyList()
        }
    }

    /**
     * Folder context = the folder and its descendants (browse semantics, R9-10: an opened parent
     * includes its recursively excluded children), folder by folder in path order.
     */
    private fun folderPool(folderId: Long, songs: List<Song>, folders: List<Folder>): List<Long> {
        val children = folders.groupBy { it.parentId }
        val subtree = LinkedHashSet<Long>()
        val stack = ArrayDeque<Long>().apply { addLast(folderId) }
        while (stack.isNotEmpty()) {
            val next = stack.removeLast()
            if (!subtree.add(next)) continue
            children[next]?.forEach { stack.addLast(it.id) }
        }
        val pathOf = folders.associate { it.id to it.relPath }
        return songs.filter { it.folderId in subtree }
            .groupBy { it.folderId }
            .toSortedMap(compareBy<Long>({ if (it == folderId) "" else pathOf[it].orEmpty() }, { it }))
            .values
            .flatMap { LibraryBrowse.orderedTracks(it) }
            .map { it.id }
    }

    private const val COMPACT_PREFIX = "h:"
    private const val FNV_OFFSET = -0x340d631b7bdddcdbL
    private const val FNV_PRIME = 0x100000001b3L
}