package dev.trackforge.player.core.common

/**
 * §18.2 Queue tab helpers: context header and jump-to-current index.
 * Playback context (album/playlist/…) is not modeled on PlaybackState yet, so the
 * header is the explicit-queue summary plus the current title when one is playing.
 */
object QueueTab {

    fun currentIndex(itemIds: List<Long>, currentId: Long?): Int {
        if (currentId == null) return -1
        return itemIds.indexOf(currentId)
    }

    fun contextHeader(count: Int, currentTitle: String?): String {
        val songs = if (count == 1) "1 song" else "$count songs"
        val title = currentTitle?.trim().orEmpty()
        return if (title.isEmpty()) "Queue · $songs" else "Queue · $songs · $title"
    }
}
