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
 * Context type/id live on the singleton [PlaybackState] row.
 */
interface QueueRepository {
    fun observeQueue(): Flow<List<QueueItem>>
    fun observeQueueWithSongs(): Flow<List<QueueEntry>>
    fun observePlaybackState(): Flow<PlaybackState>

    /** Inserts after current and its pending PLAY_NEXT block; front if no current item. */
    suspend fun playNext(songId: Long)

    /** Appends to the end of the queue — §9. */
    suspend fun addToQueue(songId: Long)

    /** Inserts at the very front of the queue and makes it the current item — tap-to-play (§18.1). */
    suspend fun playNow(songId: Long)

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
    suspend fun setContext(contextType: String?, contextId: String?)
}
