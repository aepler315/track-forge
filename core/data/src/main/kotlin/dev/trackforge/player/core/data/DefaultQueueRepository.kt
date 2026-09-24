package dev.trackforge.player.core.data

import dev.trackforge.player.core.database.dao.PlaybackStateDao
import dev.trackforge.player.core.database.dao.QueueDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultQueueRepository @Inject constructor(
    private val queueDao: QueueDao,
    private val playbackStateDao: PlaybackStateDao,
    private val songDao: SongDao,
) : QueueRepository {

    override fun observeQueue(): Flow<List<QueueItem>> = queueDao.observeAll()

    override fun observeQueueWithSongs(): Flow<List<QueueEntry>> =
        combine(queueDao.observeAll(), songDao.observeAll()) { items, songs ->
            val songsById = songs.associateBy { it.id }
            items.mapNotNull { item -> songsById[item.songId]?.let { QueueEntry(item, it) } }
        }

    override fun observePlaybackState(): Flow<PlaybackState> =
        playbackStateDao.observe().map { it ?: PlaybackState() }

    override suspend fun playNext(songId: Long) {
        val current = queueDao.getAll()
        val insertIndex = current.indexOfLast { it.source == QueueItemSource.PLAY_NEXT } + 1
        val newItem = QueueItem(songId = songId, position = 0, source = QueueItemSource.PLAY_NEXT, addedAt = System.currentTimeMillis())
        persistReordered(current.toMutableList().apply { add(insertIndex, newItem) })
    }

    override suspend fun addToQueue(songId: Long) {
        val current = queueDao.getAll()
        val newItem = QueueItem(songId = songId, position = 0, source = QueueItemSource.APPEND, addedAt = System.currentTimeMillis())
        persistReordered(current + newItem)
    }

    override suspend fun playNow(songId: Long) {
        val current = queueDao.getAll()
        val newItem = QueueItem(songId = songId, position = 0, source = QueueItemSource.PLAY_NEXT, addedAt = System.currentTimeMillis())
        persistReordered(current.toMutableList().apply { add(0, newItem) })
        val insertedId = queueDao.getAll().first().id
        setCurrentItem(insertedId, positionMs = 0)
    }

    override suspend fun remove(queueItemId: Long) {
        persistReordered(queueDao.getAll().filterNot { it.id == queueItemId })
    }

    override suspend fun move(fromPosition: Int, toPosition: Int) {
        val current = queueDao.getAll().toMutableList()
        if (fromPosition !in current.indices || toPosition !in current.indices) return
        current.add(toPosition, current.removeAt(fromPosition))
        persistReordered(current)
    }

    override suspend fun clear() {
        queueDao.clear()
    }

    override suspend fun setShuffleMode(mode: ShuffleMode) {
        updateState { it.copy(shuffleMode = mode) }
    }

    override suspend fun setRepeatMode(mode: RepeatMode) {
        updateState { it.copy(repeatMode = mode) }
    }

    override suspend fun setVariantMode(mode: dev.trackforge.player.core.model.VariantMode) {
        updateState { it.copy(variantMode = mode) }
    }

    override suspend fun setCurrentItem(queueItemId: Long?, positionMs: Long) {
        updateState { it.copy(currentQueueItemId = queueItemId, positionMs = positionMs) }
    }

    override suspend fun setContext(contextType: String?, contextId: String?) {
        updateState { it.copy(contextType = contextType, contextId = contextId) }
    }

    /**
     * Full read-modify-rewrite rather than in-place SQL shifts: the explicit queue is small
     * (tens of items), so simplicity and correctness win over avoiding a full rewrite per
     * mutation. Existing rows keep their id (upsert-in-place); only genuinely new items (id = 0)
     * get a fresh one.
     */
    private suspend fun persistReordered(items: List<QueueItem>) {
        queueDao.clear()
        queueDao.upsertAll(items.mapIndexed { index, item -> item.copy(position = index) })
    }

    private suspend fun updateState(transform: (PlaybackState) -> PlaybackState) {
        val current = playbackStateDao.observe().first() ?: PlaybackState()
        playbackStateDao.upsert(transform(current))
    }
}
