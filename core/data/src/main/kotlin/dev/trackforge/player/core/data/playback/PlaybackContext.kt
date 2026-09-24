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

    fun pool(
        type: String,
        id: String,
        songs: List<Song>,
        folders: List<Folder>,
    ): List<Long> {
        val allowed = ShuffleOrder.withoutExcluded(songs, folders, honorExclusions = true)
        return when (type) {
            ALL_SONGS -> LibraryBrowse.orderedTracks(allowed).map { it.id }
            ALBUM -> {
                val key = parseAlbum(id) ?: return emptyList()
                LibraryBrowse.albumPage(allowed, key, folders)?.songIds.orEmpty()
            }
            ARTIST -> LibraryBrowse.artistPage(allowed, id, folders).allSongIds
            FOLDER -> {
                val folderId = id.toLongOrNull() ?: return emptyList()
                LibraryBrowse.orderedTracks(allowed.filter { it.folderId == folderId }).map { it.id }
            }
            LIST, SEARCH, PLAYLIST -> {
                val allowedIds = allowed.map { it.id }.toHashSet()
                parseList(id).filter { it in allowedIds }
            }
            else -> emptyList()
        }
    }
}
