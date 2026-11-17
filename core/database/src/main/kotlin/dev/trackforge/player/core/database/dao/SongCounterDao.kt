package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.trackforge.player.core.model.SongCounter
import kotlinx.coroutines.flow.Flow

/**
 * §4 `song_counters` / §7 [R7-12] (v13). Basic CRUD plus the event-close increment and the
 * rebuild-from-play_events statement (§4 "rebuildable from play_events"); M2-B3 wires them into
 * the event-close transaction.
 */
@Dao
interface SongCounterDao {
    @Query("SELECT * FROM song_counters WHERE songId = :songId")
    suspend fun get(songId: Long): SongCounter?

    @Query("SELECT * FROM song_counters WHERE songId = :songId")
    fun observe(songId: Long): Flow<SongCounter?>

    @Query("SELECT * FROM song_counters WHERE songId IN (:songIds)")
    suspend fun getByIds(songIds: List<Long>): List<SongCounter>

    @Query("SELECT * FROM song_counters")
    suspend fun getAll(): List<SongCounter>

    @Upsert
    suspend fun upsert(counter: SongCounter)

    @Upsert
    suspend fun upsertAll(counters: List<SongCounter>)

    @Query("DELETE FROM song_counters WHERE songId = :songId")
    suspend fun delete(songId: Long)

    @Query("DELETE FROM song_counters")
    suspend fun deleteAll()

    @Query("INSERT OR IGNORE INTO song_counters (songId, playCount, skipCount) VALUES (:songId, 0, 0)")
    suspend fun ensureRow(songId: Long)

    @Query(
        "UPDATE song_counters SET playCount = playCount + :played, skipCount = skipCount + :skipped, " +
            "firstPlayedAt = MIN(COALESCE(firstPlayedAt, :startedAt), :startedAt), " +
            "lastPlayedAt = MAX(COALESCE(lastPlayedAt, :startedAt), :startedAt) WHERE songId = :songId",
    )
    suspend fun increment(songId: Long, played: Int, skipped: Int, startedAt: Long)

    /**
     * Adds one closed event: [played]/[skipped] are 0 or 1. Creates the row on first use;
     * first/last played follow the event's [startedAt]. Two statements, not an UPSERT clause:
     * `ON CONFLICT DO UPDATE` needs SQLite 3.24 and minSdk 26 ships 3.18.
     */
    @Transaction
    suspend fun addEvent(songId: Long, played: Int, skipped: Int, startedAt: Long) {
        ensureRow(songId)
        increment(songId, played, skipped, startedAt)
    }

    /**
     * Recomputes every row from play_events (same rule as the v13 backfill): played = completed,
     * skip = effective endReason SKIP and not completed (legacy NULL endReason derives from
     * skippedAtMs, §4.1 [R4.1-08]). Callers run [deleteAll] first, in one transaction.
     */
    @Query(
        "INSERT INTO song_counters (songId, playCount, skipCount, firstPlayedAt, lastPlayedAt) " +
            "SELECT songId, SUM(CASE WHEN completed = 1 THEN 1 ELSE 0 END), " +
            "SUM(CASE WHEN completed = 0 AND COALESCE(endReason, CASE WHEN skippedAtMs IS NOT NULL " +
            "THEN 'SKIP' ELSE 'NATURAL' END) = 'SKIP' THEN 1 ELSE 0 END), MIN(startedAt), MAX(startedAt) " +
            "FROM play_events GROUP BY songId",
    )
    suspend fun insertRebuiltFromEvents()
}
