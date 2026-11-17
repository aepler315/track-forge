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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultQueueRepository @Inject constructor(
    private val queueDao: QueueDao,
    private val playbackStateDao: PlaybackStateDao,
    private val songDao: SongDao,
) : QueueRepository {

    /** Serializes read-modify-write mutations so concurrent callers cannot interleave. */
    private val mutex = Mutex()
    private val stateMutex = Mutex()

    override fun observeQueue(): Flow<List<QueueItem>> = queueDao.observeAll()

    override fun observeQueueWithSongs(): Flow<List<QueueEntry>> =
        combine(queueDao.observeAll(), songDao.observeAll()) { items, songs ->
            val songsById = songs.associateBy { it.id }
            items.mapNotNull { item -> songsById[item.songId]?.let { QueueEntry(item, it) } }
        }

    override fun observePlaybackState(): Flow<PlaybackState> =
        playbackStateDao.observe().map { it ?: PlaybackState() }

    override suspend fun playNext(songId: Long, immediate: Boolean) = mutex.withLock {
        val current = queueDao.getAll()
        val index = QueueOps.playNextIndex(current, currentId(), immediate)
        persist(current, current.toMutableList().apply { add(index, newItem(songId, QueueItemSource.PLAY_NEXT)) })
    }

    override suspend fun addToQueue(songId: Long) = mutex.withLock {
        val current = queueDao.getAll()
        val index = QueueOps.appendIndex(current, currentId())
        persist(current, current.toMutableList().apply { add(index, newItem(songId, QueueItemSource.APPEND)) })
    }

    override suspend fun playNow(songId: Long) {
        startContext(listOf(songId))
    }

    override suspend fun startContext(songIds: List<Long>): Long? = mutex.withLock {
        val first = songIds.firstOrNull() ?: return@withLock null
        val current = queueDao.getAll()
        val (next, startIndex) = QueueOps.withNewContext(
            items = current,
            currentId = currentId(),
            startSongId = first,
            followingSongIds = songIds.drop(1),
            newItem = { newItem(it, QueueItemSource.CONTEXT) },
        )
        persist(current, next)
        val insertedId = queueDao.getAll().getOrNull(startIndex)?.id ?: return@withLock null
        updateState { it.copy(currentQueueItemId = insertedId, positionMs = 0L) }
        insertedId
    }

    override suspend fun appendContext(songId: Long): Long = mutex.withLock {
        val current = queueDao.getAll()
        persist(current, current + newItem(songId, QueueItemSource.CONTEXT))
        queueDao.getAll().last().id
    }

    override suspend fun reorderUpcoming(orderedItemIds: List<Long>) = mutex.withLock {
        val current = queueDao.getAll()
        val cid = currentId()
        val ci = QueueOps.currentIndex(current, cid)
        val upcoming = current.drop(ci + 1)
        persist(current, QueueOps.withUpcoming(current, cid, QueueOps.reordered(upcoming, orderedItemIds)))
    }

    override suspend fun reorderAll(orderedItemIds: List<Long>) = mutex.withLock {
        val current = queueDao.getAll()
        persist(current, QueueOps.reordered(current, orderedItemIds))
    }

    override suspend fun remove(queueItemId: Long) = mutex.withLock {
        val current = queueDao.getAll()
        persist(current, current.filterNot { it.id == queueItemId })
    }

    override suspend fun move(fromPosition: Int, toPosition: Int) = mutex.withLock {
        val current = queueDao.getAll()
        if (fromPosition !in current.indices || toPosition !in current.indices) return@withLock
        val next = current.toMutableList().apply { add(toPosition, removeAt(fromPosition)) }
        persist(current, next)
    }

    override suspend fun clear() = mutex.withLock {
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

    override suspend fun setPosition(queueItemId: Long, positionMs: Long) {
        updateState { if (it.currentQueueItemId == queueItemId) it.copy(positionMs = positionMs) else it }
    }

    override suspend fun setContext(contextType: String?, contextId: String?) {
        updateState { it.copy(contextType = contextType, contextId = contextId) }
    }

    private suspend fun currentId(): Long? = playbackStateDao.observe().first()?.currentQueueItemId

    private fun newItem(songId: Long, source: QueueItemSource) =
        QueueItem(songId = songId, position = 0, source = source, addedAt = System.currentTimeMillis())

    /**
     * Writes only what changed (§21.1): an insert or reorder upserts the rows whose position moved
     * plus the new row; an append writes one row. Existing rows keep their id (upsert-in-place);
     * only genuinely new items (id = 0) get a fresh one. A removal still clears and rewrites, as
     * the DAO has no keyed delete.
     */
    private suspend fun persist(old: List<QueueItem>, next: List<QueueItem>) {
        val positioned = QueueOps.positioned(next)
        val keptIds = positioned.mapNotNullTo(HashSet()) { it.id.takeIf { id -> id != 0L } }
        if (old.any { it.id !in keptIds }) {
            queueDao.clear()
            queueDao.upsertAll(positioned)
            return
        }
        val oldById = old.associateBy { it.id }
        val changed = positioned.filter { it.id == 0L || oldById[it.id] != it }
        if (changed.isNotEmpty()) queueDao.upsertAll(changed)
    }

    private suspend fun updateState(transform: (PlaybackState) -> PlaybackState) = stateMutex.withLock {
        val current = playbackStateDao.observe().first() ?: PlaybackState()
        val next = transform(current)
        if (next != current) playbackStateDao.upsert(next)
    }
}
