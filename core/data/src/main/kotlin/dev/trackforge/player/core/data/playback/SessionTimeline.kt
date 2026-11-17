package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource

/**
 * §9.1 session timeline contract, pure composition (no Media3 types).
 *
 * - [R9.1-01] H = [HISTORY] rows before the current one, the current row, the whole explicit
 *   queue (PLAY_NEXT / APPEND rows), then the next K = [LOOKAHEAD] context rows, in play order.
 * - [R9.1-02] uid = the `queue_items` row id, so a song queued twice never collides; mediaId =
 *   songId (a cue child is its own song row).
 *
 * This codebase materialises context rows as `queue_items` (source CONTEXT, §9 R9.1-03), so
 * look-ahead rows carry a row id too and the `ctx:<contextId>:<ordinal>` form is not needed.
 * `TrackForgePlayer` publishes [compose] as its Media3 playlist (BN-260); [navigationOrder] is the
 * [R9.1-04] queue order for a remote `seekTo(index)`.
 */
object SessionTimeline {
    const val HISTORY = 10
    const val LOOKAHEAD = 50

    data class Item(val uid: String, val mediaId: String, val queueItemId: Long)

    /** [R9.1-02] Media3 `MediaItemData` uid for a queue row. */
    fun uid(item: QueueItem): String = "q:${item.id}"

    fun compose(
        queue: List<QueueEntry>,
        currentQueueItemId: Long?,
        history: Int = HISTORY,
        lookahead: Int = LOOKAHEAD,
    ): List<Item> {
        val current = queue.indexOfFirst { it.queueItem.id == currentQueueItemId }
        if (current < 0) return emptyList()
        val out = ArrayList<Item>(history + 1 + lookahead)
        for (i in (current - history).coerceAtLeast(0)..current) out += item(queue[i])
        var context = 0
        for (i in current + 1 until queue.size) {
            val entry = queue[i]
            if (entry.queueItem.source == QueueItemSource.CONTEXT) {
                if (context >= lookahead) continue
                context++
            }
            out += item(entry)
        }
        return out
    }

    private fun item(entry: QueueEntry) =
        Item(uid = uid(entry.queueItem), mediaId = entry.song.id.toString(), queueItemId = entry.queueItem.id)

    /**
     * [R9.1-04] queue order for jumping from [currentQueueItemId] to [targetQueueItemId], or null
     * when the order stays as it is.
     *
     * A forward jump onto a CONTEXT row "jumps within the context, moves the cursor and keeps the
     * explicit queue": the skipped CONTEXT rows move behind the target (they become history, and
     * the cursor — the last CONTEXT row at or before the current one — lands on the target),
     * while the skipped PLAY_NEXT / APPEND rows move to just after it, still up next. A backward
     * jump (a history row, replayed as a manual previous) and a jump onto an explicit row keep the
     * order.
     */
    fun navigationOrder(
        queue: List<QueueItem>,
        currentQueueItemId: Long?,
        targetQueueItemId: Long,
    ): List<Long>? {
        val current = queue.indexOfFirst { it.id == currentQueueItemId }
        val target = queue.indexOfFirst { it.id == targetQueueItemId }
        if (current < 0 || target <= current + 1) return null
        if (queue[target].source != QueueItemSource.CONTEXT) return null
        val skipped = queue.subList(current + 1, target)
        val explicit = skipped.filter { it.source != QueueItemSource.CONTEXT }
        if (explicit.isEmpty()) return null
        val out = ArrayList<Long>(queue.size)
        for (i in 0..current) out += queue[i].id
        skipped.filter { it.source == QueueItemSource.CONTEXT }.mapTo(out) { it.id }
        out += queue[target].id
        explicit.mapTo(out) { it.id }
        for (i in target + 1 until queue.size) out += queue[i].id
        return out
    }
}
