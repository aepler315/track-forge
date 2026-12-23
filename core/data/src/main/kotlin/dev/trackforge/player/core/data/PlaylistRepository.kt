package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.PlaylistItem
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.Flow

/** A playlist entry joined with its song where resolvable — null [song] means the file is currently missing. */
data class PlaylistItemEntry(val item: PlaylistItem, val song: Song?)

/**
 * Playlists (§4/§18.1) plus m3u8 import/export (§20). Import/export operate on in-memory text —
 * actual file reads/writes (SAF) are the caller's job; this only knows playlist data and the
 * m3u8 format via [dev.trackforge.player.core.common.M3u8Format].
 */
interface PlaylistRepository {
    fun observePlaylists(): Flow<List<Playlist>>
    fun observeItems(playlistId: Long): Flow<List<PlaylistItemEntry>>

    suspend fun createPlaylist(name: String): Long
    suspend fun renamePlaylist(playlistId: Long, name: String)
    suspend fun deletePlaylist(playlistId: Long)

    /** [relPath] is stored only when [songId] is null or that song has no portable identity (§4 [R4-01]). */
    suspend fun addSong(playlistId: Long, songId: Long?, relPath: String)
    /** Adds a picker selection atomically, so retrying after a failure cannot duplicate a partial batch. */
    suspend fun addSongs(playlistId: Long, songs: List<Song>)
    suspend fun removeItem(playlistId: Long, itemId: Long)
    suspend fun move(playlistId: Long, fromPosition: Int, toPosition: Int)

    /** Creates a new playlist named [playlistName] from parsed m3u8 [content]; returns its id. */
    suspend fun importM3u8(playlistName: String, content: String): Long

    suspend fun exportM3u8(playlistId: Long): String
}
