package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.Flow

/** A queue entry joined with the song it points at, for display. */
data class QueueEntry(val queueItem: QueueItem, val song: Song)

/**
 * The explicit queue (§9) — items a user placed via Play Next / Add to Queue, on top of whatever
 * context (album/playlist/etc.) is playing. The context itself isn't modeled here; only the
 * persisted explicit list and the singleton playback/shuffle/repeat state are.
 */
interface QueueRepository {
    fun observeQueue(): Flow<List<QueueItem>>
    fun observeQueueWithSongs(): Flow<List<QueueEntry>>
    fun observePlaybackState(): Flow<PlaybackState>

    /** Inserts after the last PLAY_NEXT item (or at the very front if there isn't one) — §9. */
    suspend fun playNext(songId: Long)

    /** Appends to the end of the queue — §9. */
    suspend fun addToQueue(songId: Long)

    /** Inserts at the very front of the queue and makes it the current item — tap-to-play (§18.1). */
    suspend fun playNow(songId: Long)

    suspend fun remove(queueItemId: Long)
    suspend fun move(fromPosition: Int, toPosition: Int)
    suspend fun clear()

    suspend fun setShuffleMode(mode: ShuffleMode)
    suspend fun setRepeatMode(mode: RepeatMode)
    suspend fun setVariantMode(mode: dev.trackforge.player.core.model.VariantMode)
    suspend fun setCurrentItem(queueItemId: Long?, positionMs: Long)
}
