package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.trackforge.player.core.model.SongCounter
import kotlinx.coroutines.flow.Flow

/** §4 [R4-09] over a `play_events` row; a legacy null end reason derives from `skippedAtMs`. */
internal const val EVENT_IS_SKIP =
    "completed = 0 AND (endReason = 'SKIP' OR (endReason IS NULL AND skippedAtMs IS NOT NULL))"

/** The one definition of `song_counters` in terms of `play_events`; append a WHERE and GROUP BY. */
internal const val COUNTERS_FROM_EVENTS =
    "INSERT OR REPLACE INTO song_counters (songId, playCount, skipCount, firstPlayedAt, lastPlayedAt) " +
        "SELECT songId, SUM(completed), SUM(CASE WHEN $EVENT_IS_SKIP THEN 1 ELSE 0 END), " +
        "MIN(CASE WHEN completed = 1 THEN startedAt END), MAX(CASE WHEN completed = 1 THEN startedAt END) " +
        "FROM play_events"

@Dao
interface SongCounterDao {
    @Query("SELECT * FROM song_counters WHERE songId = :songId")
    suspend fun get(songId: Long): SongCounter?

    @Query("SELECT * FROM song_counters WHERE songId = :songId")
    fun observe(songId: Long): Flow<SongCounter?>

    @Query("SELECT * FROM song_counters")
    suspend fun getAll(): List<SongCounter>

    @Upsert
    suspend fun upsert(counter: SongCounter)

    @Query("DELETE FROM song_counters")
    suspend fun clear()

    @Query("$COUNTERS_FROM_EVENTS GROUP BY songId")
    suspend fun insertFromEvents()

    /** Recomputes every counter from `play_events`. */
    @Transaction
    suspend fun rebuildAll() {
        clear()
        insertFromEvents()
    }
}
