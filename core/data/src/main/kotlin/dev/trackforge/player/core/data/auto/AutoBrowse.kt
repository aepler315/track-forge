package dev.trackforge.player.core.data.auto

import dev.trackforge.player.core.data.browse.AlbumKey
import dev.trackforge.player.core.data.browse.LibraryBrowse
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.excludedFolderIds
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.AndroidAutoTabs

/** One Android Auto / Media3 library row (§17). */
data class AutoNode(
    val mediaId: String,
    val title: String,
    val subtitle: String? = null,
    val browsable: Boolean,
    val playable: Boolean,
)

data class AutoSnapshot(
    val songs: List<Song> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val roots: List<Root> = emptyList(),
    val playlistSongs: Map<Long, List<Song>> = emptyMap(),
)

/**
 * Auto browse tree. [HIDE_REMOTE] and [PRIVATE] folders (and recursive descendants) are
 * always omitted — private content is never exposed to Auto even while revealed on the phone.
 */
object AutoBrowse {
    const val ROOT = "root"
    const val TAB_PREFIX = "tab:"
    const val ARTIST_PREFIX = "artist:"
    const val ALBUM_PREFIX = "album:"
    const val SONG_PREFIX = "song:"
    const val PLAYLIST_PREFIX = "playlist:"
    const val FOLDER_PREFIX = "folder:"

    fun hiddenFolderIds(folders: List<Folder>): Set<Long> =
        excludedFolderIds(folders, FolderFlag.HIDE_REMOTE) +
            excludedFolderIds(folders, FolderFlag.PRIVATE)

    fun visibleSongs(songs: List<Song>, folders: List<Folder>): List<Song> {
        val hidden = hiddenFolderIds(folders)
        return songs.filter { it.folderId !in hidden && PrivacyFilter.publicSong(it, folders, false) != null }
    }

    fun children(parentId: String, snap: AutoSnapshot, tabs: List<String>): List<AutoNode> {
        val visible = visibleSongs(snap.songs, snap.folders)
        val hidden = hiddenFolderIds(snap.folders)
        return when {
            parentId == ROOT -> tabs.map { tabNode(it) }
            parentId == tabId("artists") ->
                LibraryBrowse.artists(visible, snap.folders).map { artistNode(it.name, it.songCount) }
            parentId == tabId("albums") ->
                LibraryBrowse.albums(visible, snap.folders).map { albumNode(it.key, it.artist) }
            parentId == tabId("songs") -> visible.sortedBy { (it.title ?: it.fileName).lowercase() }.map { songNode(it) }
            parentId == tabId("playlists") -> snap.playlists.map { playlistNode(it) }
            parentId == tabId("folders") -> topFolders(snap, hidden).map { folderNode(it) }
            parentId.startsWith(ARTIST_PREFIX) -> artistChildren(decode(parentId.removePrefix(ARTIST_PREFIX)), visible, snap.folders)
            parentId.startsWith(ALBUM_PREFIX) -> albumTracks(parentId, visible, snap.folders).map { songNode(it) }
            parentId.startsWith(PLAYLIST_PREFIX) -> {
                val id = parentId.removePrefix(PLAYLIST_PREFIX).toLongOrNull() ?: return emptyList()
                visibleSongs(snap.playlistSongs[id].orEmpty(), snap.folders).map { songNode(it) }
            }
            parentId.startsWith(FOLDER_PREFIX) -> folderChildren(parentId, snap, hidden)
            else -> emptyList()
        }
    }

    fun item(mediaId: String, snap: AutoSnapshot, tabs: List<String>): AutoNode? {
        if (mediaId == ROOT) return AutoNode(ROOT, "TrackForge", browsable = true, playable = false)
        children(ROOT, snap, tabs).firstOrNull { it.mediaId == mediaId }?.let { return it }
        val parent = parentOf(mediaId) ?: return songNodeOrNull(mediaId, snap)
        return children(parent, snap, tabs).firstOrNull { it.mediaId == mediaId }
            ?: songNodeOrNull(mediaId, snap)
    }

    fun playIds(mediaId: String, snap: AutoSnapshot): List<Long> {
        val visible = visibleSongs(snap.songs, snap.folders)
        val hidden = hiddenFolderIds(snap.folders)
        return when {
            mediaId.startsWith(SONG_PREFIX) -> {
                val id = mediaId.removePrefix(SONG_PREFIX).toLongOrNull() ?: return emptyList()
                visible.firstOrNull { it.id == id }?.let { listOf(it.id) }.orEmpty()
            }
            mediaId.startsWith(ALBUM_PREFIX) -> albumTracks(mediaId, visible, snap.folders).map { it.id }
            mediaId.startsWith(ARTIST_PREFIX) -> {
                val name = decode(mediaId.removePrefix(ARTIST_PREFIX))
                LibraryBrowse.artistPage(visible, name, snap.folders).allSongIds
            }
            mediaId.startsWith(PLAYLIST_PREFIX) -> {
                val id = mediaId.removePrefix(PLAYLIST_PREFIX).toLongOrNull() ?: return emptyList()
                visibleSongs(snap.playlistSongs[id].orEmpty(), snap.folders).map { it.id }
            }
            mediaId.startsWith(FOLDER_PREFIX) -> {
                val id = mediaId.removePrefix(FOLDER_PREFIX).toLongOrNull() ?: return emptyList()
                visible.filter { it.folderId == id }.map { it.id }
            }
            mediaId == tabId("songs") -> visible.map { it.id }
            else -> emptyList()
        }
    }

    fun page(items: List<AutoNode>, page: Int, pageSize: Int): List<AutoNode> {
        if (pageSize <= 0) return items
        val from = (page * pageSize).coerceAtLeast(0)
        if (from >= items.size) return emptyList()
        return items.subList(from, (from + pageSize).coerceAtMost(items.size))
    }

    fun tabId(id: String): String = "$TAB_PREFIX$id"

    private fun tabNode(id: String) = AutoNode(
        mediaId = tabId(id),
        title = AndroidAutoTabs.label(id),
        browsable = true,
        playable = id == "songs",
    )

    private fun artistNode(name: String, songCount: Int) = AutoNode(
        mediaId = ARTIST_PREFIX + encode(name),
        title = name,
        subtitle = "$songCount",
        browsable = true,
        playable = true,
    )

    private fun albumNode(key: AlbumKey, artist: String) = AutoNode(
        mediaId = albumId(key),
        title = key.title,
        subtitle = artist,
        browsable = true,
        playable = true,
    )

    private fun songNode(song: Song) = AutoNode(
        mediaId = SONG_PREFIX + song.id,
        title = song.title ?: song.fileName,
        subtitle = song.artist,
        browsable = false,
        playable = true,
    )

    private fun playlistNode(playlist: Playlist) = AutoNode(
        mediaId = PLAYLIST_PREFIX + playlist.id,
        title = playlist.name,
        browsable = true,
        playable = true,
    )

    private fun folderNode(folder: Folder) = AutoNode(
        mediaId = FOLDER_PREFIX + folder.id,
        title = folderName(folder),
        browsable = true,
        playable = true,
    )

    private fun artistChildren(name: String, songs: List<Song>, folders: List<Folder>): List<AutoNode> {
        val page = LibraryBrowse.artistPage(songs, name, folders)
        return page.albums.map { albumNode(it.key, it.artist) } + page.looseSongs.map { songNode(it) }
    }

    private fun albumTracks(mediaId: String, songs: List<Song>, folders: List<Folder>): List<Song> {
        val key = parseAlbumId(mediaId) ?: return emptyList()
        return LibraryBrowse.albumPage(songs, key, folders)?.songIds
            ?.mapNotNull { id -> songs.firstOrNull { it.id == id } }
            .orEmpty()
    }

    private fun folderChildren(mediaId: String, snap: AutoSnapshot, hidden: Set<Long>): List<AutoNode> {
        val id = mediaId.removePrefix(FOLDER_PREFIX).toLongOrNull() ?: return emptyList()
        if (id in hidden) return emptyList()
        val childFolders = snap.folders.filter { it.parentId == id && it.id !in hidden }.map { folderNode(it) }
        val songs = visibleSongs(snap.songs, snap.folders).filter { it.folderId == id }.map { songNode(it) }
        return childFolders + songs
    }

    private fun topFolders(snap: AutoSnapshot, hidden: Set<Long>): List<Folder> {
        val main = snap.roots.filter { it.enabled && it.type == RootType.MAIN }.map { it.id }.toSet()
        return snap.folders.filter { folder ->
            folder.parentId == null && folder.rootId in main && folder.id !in hidden
        }
    }

    private fun albumId(key: AlbumKey): String = "$ALBUM_PREFIX${key.folderId}:${encode(key.title)}"

    private fun parseAlbumId(mediaId: String): AlbumKey? {
        val rest = mediaId.removePrefix(ALBUM_PREFIX)
        val sep = rest.indexOf(':')
        if (sep <= 0) return null
        val folderId = rest.take(sep).toLongOrNull() ?: return null
        val title = decode(rest.substring(sep + 1))
        if (title.isEmpty()) return null
        return AlbumKey(folderId, title)
    }

    private fun parentOf(mediaId: String): String? = when {
        mediaId.startsWith(TAB_PREFIX) -> ROOT
        mediaId.startsWith(ARTIST_PREFIX) -> tabId("artists")
        mediaId.startsWith(ALBUM_PREFIX) -> tabId("albums")
        mediaId.startsWith(PLAYLIST_PREFIX) -> tabId("playlists")
        mediaId.startsWith(FOLDER_PREFIX) -> tabId("folders")
        mediaId.startsWith(SONG_PREFIX) -> tabId("songs")
        else -> null
    }

    private fun songNodeOrNull(mediaId: String, snap: AutoSnapshot): AutoNode? {
        if (!mediaId.startsWith(SONG_PREFIX)) return null
        val id = mediaId.removePrefix(SONG_PREFIX).toLongOrNull() ?: return null
        val song = visibleSongs(snap.songs, snap.folders).firstOrNull { it.id == id } ?: return null
        return songNode(song)
    }

    private fun folderName(folder: Folder): String {
        val name = folder.relPath.substringAfterLast('/', folder.relPath)
        return name.ifBlank { "Folder" }
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun decode(value: String): String =
        java.net.URLDecoder.decode(value, Charsets.UTF_8.name())
}
