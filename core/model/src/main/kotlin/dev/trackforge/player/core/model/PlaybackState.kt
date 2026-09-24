package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** §9 shuffle modes. Only the mode selection is persisted here — the shuffle algorithm itself is engine/playback work. */
enum class ShuffleMode {
    OFF,
    SONGS,
    ALBUM_BLOCKS,
    ARTIST_BLOCKS,
    WITHIN_CONTEXT,
}

/** §9 repeat modes. */
enum class RepeatMode {
    OFF,
    QUEUE,
    ONE,
}

/**
 * Singleton row (§9: "Queue and position persist across process death"). `currentQueueItemId`
 * points at a [QueueItem]; null means nothing from the explicit queue is current (e.g. playing
 * from context with an empty queue).
 */
@Entity(tableName = "playback_state")
data class PlaybackState(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val currentQueueItemId: Long? = null,
    val positionMs: Long = 0,
    val shuffleMode: ShuffleMode = ShuffleMode.OFF,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val variantMode: VariantMode = VariantMode.MAIN,
    /** §9 playback context (album/artist/folder/playlist/search/all-songs). */
    val contextType: String? = null,
    val contextId: String? = null,
) {
    companion object {
        const val SINGLETON_ID = 0
    }
}
