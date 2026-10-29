package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.PlaybackState
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaybackStateDao {
    // Literal 0 rather than PlaybackState.SINGLETON_ID: Room/KSP requires @Query's value to be a
    // literal constant it can read at annotation-processing time, not rely on Kotlin's constant
    // folding for a cross-file const val reference.
    @Query("SELECT * FROM playback_state WHERE id = 0")
    fun observe(): Flow<PlaybackState?>

    @Query("SELECT * FROM playback_state WHERE id = 0")
    suspend fun get(): PlaybackState?

    @Query("UPDATE playback_state SET positionMs = :positionMs WHERE id = 0 AND currentQueueItemId = :expectedItemId")
    suspend fun updatePosition(expectedItemId: Long, positionMs: Long)

    @Upsert
    suspend fun upsert(state: PlaybackState)
}
