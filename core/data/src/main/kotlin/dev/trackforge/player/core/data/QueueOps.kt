package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource

/**
 * Pure list arithmetic for the explicit queue (§9 R9-01…R9-05, R9.1-03). The repository and the
 * in-memory test fakes share it so insertion rules cannot drift between them.
 *
 * Layout invariant maintained by these helpers:
 * `history… · current · Up next (PLAY_NEXT/APPEND) · context continuation (CONTEXT)`.
 * Items before the current one are history and are never targeted by inserts.
 */
object QueueOps {

    /** History rows kept before the current item when a new context starts (Previous still works). */
    const val HISTORY_KEEP = 100

    fun currentIndex(items: List<QueueItem>, currentId: Long?): Int =
        if (currentId == null) -1 else items.indexOfFirst { it.id == currentId }

    /**
     * R9-02 Play Next. *After last play-next item*: after the current item and its contiguous
     * pending PLAY_NEXT block. *Immediately next*: directly after the current item. With no
     * current item, the block is measured from the front of the queue.
     */
    fun playNextIndex(items: List<QueueItem>, currentId: Long?, immediate: Boolean): Int {
        val start = currentIndex(items, currentId) + 1
        if (immediate) return start
        var i = start
        while (i < items.size && items[i].source == QueueItemSource.PLAY_NEXT) i++
        return i
    }

    /**
     * Add to Queue: appends to Up next, i.e. after the last upcoming user item, so the context
     * continuation (CONTEXT rows) still plays after everything the user enqueued (R9-04).
     */
    fun appendIndex(items: List<QueueItem>, currentId: Long?): Int {
        val ci = currentIndex(items, currentId)
        for (i in items.lastIndex downTo ci + 1) {
            if (items[i].source != QueueItemSource.CONTEXT) return i + 1
        }
        return ci + 1
    }

    /**
     * Start a new context at [startSongId] (R9-05 play in context / play-all): keep history and
     * the current row (as history), drop upcoming CONTEXT rows, put the start song right after
     * the current row, keep pending user rows behind it, then the rest of the context.
     * Returns the new list and the index of the start row.
     */
    fun withNewContext(
        items: List<QueueItem>,
        currentId: Long?,
        startSongId: Long,
        followingSongIds: List<Long>,
        newItem: (songId: Long) -> QueueItem,
    ): Pair<List<QueueItem>, Int> {
        val ci = currentIndex(items, currentId)
        val history = items.subList(0, ci + 1).takeLast(HISTORY_KEEP + 1)
        val upcomingUser = items.drop(ci + 1).filter { it.source != QueueItemSource.CONTEXT }
        val result = ArrayList<QueueItem>(history.size + 1 + upcomingUser.size + followingSongIds.size)
        result += history
        result += newItem(startSongId)
        result += upcomingUser
        followingSongIds.forEach { result += newItem(it) }
        return result to history.size
    }

    /** Replace everything after the current row with [upcoming] (a permutation from the caller). */
    fun withUpcoming(items: List<QueueItem>, currentId: Long?, upcoming: List<QueueItem>): List<QueueItem> {
        val ci = currentIndex(items, currentId)
        return items.subList(0, ci + 1) + upcoming
    }

    /**
     * Order the whole queue by [orderedIds]; ids not listed keep their relative order at the end,
     * unknown ids are ignored.
     */
    fun reordered(items: List<QueueItem>, orderedIds: List<Long>): List<QueueItem> {
        val byId = items.associateBy { it.id }
        val seen = HashSet<Long>(orderedIds.size)
        val head = orderedIds.mapNotNull { id -> byId[id]?.takeIf { seen.add(id) } }
        return head + items.filter { it.id !in seen }
    }

    /** Dense 0-based positions matching list order. */
    fun positioned(items: List<QueueItem>): List<QueueItem> =
        items.mapIndexed { index, item -> if (item.position == index) item else item.copy(position = index) }
}
