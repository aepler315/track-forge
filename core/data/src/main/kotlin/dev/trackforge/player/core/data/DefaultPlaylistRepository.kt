package dev.trackforge.player.core.data

import dev.trackforge.player.core.common.M3u8Entry
import dev.trackforge.player.core.common.PracticeName
import dev.trackforge.player.core.common.M3u8Format
import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.database.dao.PlaylistDao
import dev.trackforge.player.core.database.dao.PlaylistItemDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.PlaylistItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultPlaylistRepository @Inject constructor(
    private val playlistDao: PlaylistDao,
    private val playlistItemDao: PlaylistItemDao,
    private val songDao: SongDao,
) : PlaylistRepository {

    override fun observePlaylists(): Flow<List<Playlist>> = playlistDao.observeAll()

    override fun observeItems(playlistId: Long): Flow<List<PlaylistItemEntry>> =
        combine(playlistItemDao.observeByPlaylist(playlistId), songDao.observeAll()) { items, songs ->
            val songsById = songs.associateBy { it.id }
            // Unlike the queue, an unresolved item (missing file) is kept, not dropped — that's
            // the whole point of storing relPath alongside a nullable songId (§4/§20).
            items.map { item -> PlaylistItemEntry(item, item.songId?.let { songsById[it] }) }
        }

    override suspend fun createPlaylist(name: String): Long {
        val now = System.currentTimeMillis()
        return playlistDao.upsert(
            Playlist(name = PracticeName.normalize(name, "Playlist"), createdAt = now, updatedAt = now),
        )
    }

    override suspend fun renamePlaylist(playlistId: Long, name: String) {
        val existing = playlistDao.getById(playlistId) ?: return
        playlistDao.upsert(
            existing.copy(
                name = PracticeName.normalize(name, existing.name),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun deletePlaylist(playlistId: Long) {
        playlistItemDao.deleteByPlaylist(playlistId)
        playlistDao.delete(playlistId)
    }

    override suspend fun addSong(playlistId: Long, songId: Long?, relPath: String) {
        val current = playlistItemDao.getByPlaylist(playlistId)
        val newItem = PlaylistItem(playlistId = playlistId, songId = songId, relPath = relPath, position = current.size)
        playlistItemDao.upsertAll(listOf(newItem))
    }

    override suspend fun removeItem(playlistId: Long, itemId: Long) {
        persistReordered(playlistId, playlistItemDao.getByPlaylist(playlistId).filterNot { it.id == itemId })
    }

    override suspend fun move(playlistId: Long, fromPosition: Int, toPosition: Int) {
        val current = playlistItemDao.getByPlaylist(playlistId).toMutableList()
        if (fromPosition !in current.indices || toPosition !in current.indices) return
        current.add(toPosition, current.removeAt(fromPosition))
        persistReordered(playlistId, current)
    }

    override suspend fun importM3u8(playlistName: String, content: String): Long {
        val playlistId = createPlaylist(playlistName)
        val entries = M3u8Format.parse(content)
        val items = entries.mapIndexed { index, entry ->
            // Reuses the §6 matcher's normKey rather than inventing a second path-comparison
            // scheme — case/whitespace-insensitive matching is exactly what's wanted here too.
            val normKey = VariantMatching.normalizeRelPath(entry.relPath)
            val song = songDao.findByNormKey(normKey)
            PlaylistItem(playlistId = playlistId, songId = song?.id, relPath = entry.relPath, position = index)
        }
        playlistItemDao.upsertAll(items)
        return playlistId
    }

    override suspend fun exportM3u8(playlistId: Long): String {
        val items = playlistItemDao.getByPlaylist(playlistId)
        val entries = items.map { item ->
            val song = item.songId?.let { songDao.getById(it) }
            M3u8Entry(
                relPath = item.relPath,
                durationSeconds = song?.let { (it.durationMs / 1000).toInt() },
                displayTitle = song?.let { "${it.artist.orEmpty()} - ${it.title ?: it.fileName}" },
            )
        }
        return M3u8Format.write(entries)
    }

    /** Full read-modify-rewrite, same rationale as QueueRepository: small lists, simplicity over in-place SQL shifts. */
    private suspend fun persistReordered(playlistId: Long, items: List<PlaylistItem>) {
        playlistItemDao.deleteByPlaylist(playlistId)
        playlistItemDao.upsertAll(items.mapIndexed { index, item -> item.copy(position = index) })
    }
}
