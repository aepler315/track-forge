package dev.trackforge.player.core.data

import androidx.room.withTransaction
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    /**
     * Serializes read-modify-write queue mutations so concurrent callers cannot interleave; each
     * mutation also runs in one Room transaction so the queue rows and the current-item pointer
     * change atomically. Not reentrant: locked bodies call the `*Locked` helpers, never another
     * public mutator.
     */
    private val mutex = Mutex()

    private suspend fun <T> locked(block: suspend () -> T): T =
        mutex.withLock { db.withTransaction { block() } }

    override fun observeQueue(): Flow<List<QueueItem>> = queueDao.observeAll()

    override fun observeQueueWithSongs(): Flow<List<QueueEntry>> =
        combine(queueDao.observeAll(), songDao.observeAll()) { items, songs ->
            val songsById = songs.associateBy { it.id }
            items.mapNotNull { item -> songsById[item.songId]?.let { QueueEntry(item, it) } }
        }

    override fun observePlaybackState(): Flow<PlaybackState> =
        playbackStateDao.observe().map { it ?: PlaybackState() }

    override suspend fun playNext(songId: Long, immediate: Boolean) = locked {
        val current = queueDao.getAll()
        val index = QueueOps.playNextIndex(current, currentId(), immediate)
        persist(current, current.toMutableList().apply { add(index, newItem(songId, QueueItemSource.PLAY_NEXT)) })
    }

    override suspend fun addToQueue(songId: Long) = locked {
        val current = queueDao.getAll()
        val index = QueueOps.appendIndex(current, currentId())
        persist(current, current.toMutableList().apply { add(index, newItem(songId, QueueItemSource.APPEND)) })
    }

    override suspend fun playNow(songId: Long) {
        startContext(listOf(songId))
    }

    override suspend fun startContext(songIds: List<Long>): Long? = locked {
        val first = songIds.firstOrNull() ?: return@locked null
        val current = queueDao.getAll()
        val (next, startIndex) = QueueOps.withNewContext(
            items = current,
            currentId = currentId(),
            startSongId = first,
            followingSongIds = songIds.drop(1),
            newItem = { newItem(it, QueueItemSource.CONTEXT) },
        )
        persist(current, next)
        val insertedId = queueDao.getAll().getOrNull(startIndex)?.id ?: return@locked null
        updateState { it.copy(currentQueueItemId = insertedId, positionMs = 0L) }
        insertedId
    }

    override suspend fun appendContext(songId: Long): Long = locked {
        val current = queueDao.getAll()
        persist(current, current + newItem(songId, QueueItemSource.CONTEXT))
        queueDao.getAll().last().id
    }

    override suspend fun reorderUpcoming(orderedItemIds: List<Long>) = locked {
        val current = queueDao.getAll()
        val cid = currentId()
        val ci = QueueOps.currentIndex(current, cid)
        val upcoming = current.drop(ci + 1)
        persist(current, QueueOps.withUpcoming(current, cid, QueueOps.reordered(upcoming, orderedItemIds)))
    }

    override suspend fun reorderAll(orderedItemIds: List<Long>) = locked {
        val current = queueDao.getAll()
        persist(current, QueueOps.reordered(current, orderedItemIds))
    }

    override suspend fun remove(queueItemId: Long) {
        removeForUndo(queueItemId)
    }

    override suspend fun removeForUndo(queueItemId: Long): RemovedQueueItem? = locked {
        val current = queueDao.getAll()
        val index = current.indexOfFirst { it.id == queueItemId }
        val item = current.getOrNull(index) ?: return@locked null
        val remaining = current.filterNot { it.id == queueItemId }
        persist(current, remaining)
        if (currentId() == queueItemId) {
            val nextId = remaining.getOrNull(index)?.id ?: remaining.lastOrNull()?.id
            updateState { it.copy(currentQueueItemId = nextId, positionMs = 0L) }
        }
        RemovedQueueItem(item, queueRevision)
    }

    override suspend fun restoreRemoved(removal: RemovedQueueItem): Boolean = locked {
        if (removal.revision != queueRevision) return@locked false
        val current = queueDao.getAll()
        if (current.any { it.id == removal.item.id }) return@locked false
        val next = current.toMutableList().apply { add(removal.item.position.coerceIn(0, current.size), removal.item) }
        persist(current, next)
        true
    }

    override suspend fun move(fromPosition: Int, toPosition: Int) = locked {
        moveLocked(fromPosition, toPosition)
    }

    override suspend fun moveItem(itemId: Long, targetId: Long) = locked {
        val items = queueDao.getAll()
        moveLocked(items.indexOfFirst { it.id == itemId }, items.indexOfFirst { it.id == targetId })
    }

    private suspend fun moveLocked(fromPosition: Int, toPosition: Int) {
        val current = queueDao.getAll()
        if (fromPosition !in current.indices || toPosition !in current.indices) return
        val next = current.toMutableList().apply { add(toPosition, removeAt(fromPosition)) }
        persist(current, next)
    }

    override suspend fun clear() = locked {
        queueDao.clear()
        queueRevision++
        updateState { it.copy(currentQueueItemId = null, positionMs = 0L) }
    }

    override suspend fun replaceQueue(songIds: List<Long>, contextType: String?, contextId: String?) = locked {
        val current = queueDao.getAll()
        persist(current, songIds.map { newItem(it, QueueItemSource.APPEND) })
        val firstId = queueDao.getAll().firstOrNull()?.id
        updateState {
            it.copy(currentQueueItemId = firstId, positionMs = 0, contextType = contextType, contextId = contextId)
        }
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

    override suspend fun updatePosition(expectedItemId: Long, positionMs: Long) =
        playbackStateDao.updatePosition(expectedItemId, positionMs)

    override suspend fun setCurrentItem(queueItemId: Long?, positionMs: Long) {
        updateState { it.copy(currentQueueItemId = queueItemId, positionMs = positionMs) }
    }

    // Same guarded single-statement UPDATE as [updatePosition] (P4 name kept for its callers).
    override suspend fun setPosition(queueItemId: Long, positionMs: Long) =
        playbackStateDao.updatePosition(queueItemId, positionMs)

    override suspend fun setContext(contextType: String?, contextId: String?) {
        updateState { it.copy(contextType = contextType, contextId = contextId) }
    }

    private suspend fun currentId(): Long? = playbackStateDao.get()?.currentQueueItemId

    private fun newItem(songId: Long, source: QueueItemSource) =
        QueueItem(songId = songId, position = 0, source = source, addedAt = System.currentTimeMillis())

    /**
     * Writes only what changed (§21.1): an insert or reorder upserts the rows whose position moved
     * plus the new row; an append writes one row. Existing rows keep their id (upsert-in-place);
     * only genuinely new items (id = 0) get a fresh one. A removal still clears and rewrites, as
     * the DAO has no keyed delete. Every structural write bumps [queueRevision], which invalidates
     * outstanding [RemovedQueueItem] undo tokens.
     */
    private suspend fun persist(old: List<QueueItem>, next: List<QueueItem>) {
        queueRevision++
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

    /**
     * The Room transaction alone serializes this read-modify-write (no separate state mutex: a
     * mutex taken inside an open queue transaction would deadlock against a caller holding it
     * while waiting for the transaction).
     */
    private suspend fun updateState(transform: suspend (PlaybackState) -> PlaybackState) = db.withTransaction {
        val current = playbackStateDao.get() ?: PlaybackState()
        val next = transform(current)
        if (next != current) playbackStateDao.upsert(next)
    }
}
