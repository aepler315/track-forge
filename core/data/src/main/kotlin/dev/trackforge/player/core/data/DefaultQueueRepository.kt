package dev.trackforge.player.core.data

import androidx.room.withTransaction
import dev.trackforge.player.core.database.AppDatabase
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
    private val db: AppDatabase,
) : QueueRepository {
    private val queueDao = db.queueDao()
    private val playbackStateDao = db.playbackStateDao()
    private val songDao = db.songDao()
    private var queueRevision = 0L

    override fun observeQueue(): Flow<List<QueueItem>> = queueDao.observeAll()

    override fun observeQueueWithSongs(): Flow<List<QueueEntry>> =
        combine(queueDao.observeAll(), songDao.observeAll()) { items, songs ->
            val songsById = songs.associateBy { it.id }
            items.mapNotNull { item -> songsById[item.songId]?.let { QueueEntry(item, it) } }
        }

    override fun observePlaybackState(): Flow<PlaybackState> =
        playbackStateDao.observe().map { it ?: PlaybackState() }

    override suspend fun playNext(songId: Long) = db.withTransaction {
        val current = queueDao.getAll()
        val currentId = playbackStateDao.get()?.currentQueueItemId
        val currentIndex = current.indexOfFirst { it.id == currentId }
        var insertIndex = currentIndex + 1
        while (insertIndex < current.size && current[insertIndex].source == QueueItemSource.PLAY_NEXT) {
            insertIndex++
        }
        val newItem = QueueItem(songId = songId, position = 0, source = QueueItemSource.PLAY_NEXT, addedAt = System.currentTimeMillis())
        persistReordered(current.toMutableList().apply { add(insertIndex, newItem) })
    }

    override suspend fun addToQueue(songId: Long) = db.withTransaction {
        val current = queueDao.getAll()
        val newItem = QueueItem(songId = songId, position = 0, source = QueueItemSource.APPEND, addedAt = System.currentTimeMillis())
        persistReordered(current + newItem)
    }

    override suspend fun playNow(songId: Long) = db.withTransaction {
        val current = queueDao.getAll()
        val newItem = QueueItem(songId = songId, position = 0, source = QueueItemSource.PLAY_NEXT, addedAt = System.currentTimeMillis())
        persistReordered(current.toMutableList().apply { add(0, newItem) })
        val insertedId = queueDao.getAll().first().id
        setCurrentItem(insertedId, positionMs = 0)
    }

    override suspend fun remove(queueItemId: Long) {
        removeForUndo(queueItemId)
    }

    override suspend fun removeForUndo(queueItemId: Long): RemovedQueueItem? = db.withTransaction {
        val current = queueDao.getAll()
        val index = current.indexOfFirst { it.id == queueItemId }
        val item = current.getOrNull(index) ?: return@withTransaction null
        val remaining = current.filterNot { it.id == queueItemId }
        persistReordered(remaining)
        if (playbackStateDao.get()?.currentQueueItemId == queueItemId) {
            setCurrentItem(remaining.getOrNull(index)?.id ?: remaining.lastOrNull()?.id, 0)
        }
        RemovedQueueItem(item, queueRevision)
    }

    override suspend fun restoreRemoved(removal: RemovedQueueItem): Boolean = db.withTransaction {
        if (removal.revision != queueRevision) return@withTransaction false
        val current = queueDao.getAll().toMutableList()
        if (current.any { it.id == removal.item.id }) return@withTransaction false
        current.add(removal.item.position.coerceIn(0, current.size), removal.item)
        persistReordered(current)
        true
    }

    override suspend fun move(fromPosition: Int, toPosition: Int) = db.withTransaction {
        val current = queueDao.getAll().toMutableList()
        if (fromPosition !in current.indices || toPosition !in current.indices) return@withTransaction
        current.add(toPosition, current.removeAt(fromPosition))
        persistReordered(current)
    }

    override suspend fun clear() = db.withTransaction {
        queueDao.clear()
        queueRevision++
        setCurrentItem(null, 0)
    }

    override suspend fun replaceQueue(songIds: List<Long>, contextType: String?, contextId: String?) = db.withTransaction {
        val now = System.currentTimeMillis()
        persistReordered(songIds.map { QueueItem(songId = it, position = 0, source = QueueItemSource.APPEND, addedAt = now) })
        updateState {
            it.copy(currentQueueItemId = queueDao.getAll().firstOrNull()?.id, positionMs = 0,
                contextType = contextType, contextId = contextId)
        }
    }

    override suspend fun moveItem(itemId: Long, targetId: Long) = db.withTransaction {
        val items = queueDao.getAll()
        move(items.indexOfFirst { it.id == itemId }, items.indexOfFirst { it.id == targetId })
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

    override suspend fun updatePosition(expectedItemId: Long, positionMs: Long) = playbackStateDao.updatePosition(expectedItemId, positionMs)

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
        queueRevision++
    }

    private suspend fun updateState(transform: suspend (PlaybackState) -> PlaybackState) = db.withTransaction {
        val current = playbackStateDao.get() ?: PlaybackState()
        playbackStateDao.upsert(transform(current))
    }
}
