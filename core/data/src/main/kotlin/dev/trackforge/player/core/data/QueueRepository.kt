package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.Flow

/** A queue entry joined with the song it points at, for display. */
data class QueueEntry(val queueItem: QueueItem, val song: Song)

/** Session-local recovery token. Valid only until the next structural queue mutation. */
data class RemovedQueueItem(val item: QueueItem, val revision: Long)

/**
 * The explicit queue (§9) — Play Next / Add to Queue on top of a playback context.
 * Context type/id live on the singleton [PlaybackState] row. Insert rules live in [QueueOps].
 */
interface QueueRepository {
    fun observeQueue(): Flow<List<QueueItem>>
    fun observeQueueWithSongs(): Flow<List<QueueEntry>>
    fun observePlaybackState(): Flow<PlaybackState>

    /**
     * R9-02 Play Next. Default: after the current item and its pending Play-Next block
     * (front if there is no current item).
     * [immediate] = §19.3 "Immediately next": directly after the current item.
     */
    suspend fun playNext(songId: Long, immediate: Boolean = false)

    /** Add to Queue — appends to Up next, ahead of the context continuation (§9). */
    suspend fun addToQueue(songId: Long)

    /**
     * Play in context (R9-05): drops upcoming CONTEXT rows, inserts [songId] as a CONTEXT row right
     * after the current item (or at the front when nothing is current), makes it current at 0 and
     * keeps pending user Up-next rows behind it.
     */
    suspend fun playNow(songId: Long)

    /**
     * Start a new context from [songIds] (play-all / shuffle-all): same transaction as [playNow] for
     * the first id, with the remaining ids appended as CONTEXT rows after Up next. Returns the new
     * current queue item id, or null when [songIds] is empty.
     */
    suspend fun startContext(songIds: List<Long>): Long?

    /** Auto-continue: append one CONTEXT row at the very end; returns its queue item id. */
    suspend fun appendContext(songId: Long): Long

    /** Replace the order of the rows after the current item (shuffle on/off). */
    suspend fun reorderUpcoming(orderedItemIds: List<Long>)

    /** Replace the order of the whole queue (reshuffle-on-wrap). */
    suspend fun reorderAll(orderedItemIds: List<Long>)

    suspend fun remove(queueItemId: Long)
    suspend fun removeForUndo(queueItemId: Long): RemovedQueueItem?
    /** Restores order/identity, but never rewinds or changes the current playback selection. */
    suspend fun restoreRemoved(removal: RemovedQueueItem): Boolean
    suspend fun move(fromPosition: Int, toPosition: Int)

    suspend fun moveItem(itemId: Long, targetId: Long)

    /** Replace queue, current selection, and context as one atomic operation. */
    suspend fun replaceQueue(songIds: List<Long>, contextType: String?, contextId: String?)
    suspend fun clear()

    suspend fun setShuffleMode(mode: ShuffleMode)
    suspend fun setRepeatMode(mode: RepeatMode)
    suspend fun setVariantMode(mode: dev.trackforge.player.core.model.VariantMode)
    suspend fun updatePosition(expectedItemId: Long, positionMs: Long)
    suspend fun setCurrentItem(queueItemId: Long?, positionMs: Long)

    /**
     * Position checkpoint (§9.4) for [queueItemId]; a no-op when another item became current
     * meanwhile, so a late checkpoint can never revert an adoption.
     */
    suspend fun setPosition(queueItemId: Long, positionMs: Long)
    suspend fun setContext(contextType: String?, contextId: String?)
}
