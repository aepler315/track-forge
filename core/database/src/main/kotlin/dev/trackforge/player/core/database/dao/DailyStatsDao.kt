package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.trackforge.player.core.model.DailyStat
import kotlinx.coroutines.flow.Flow

/** Lifetime rolled-up plays of one song (§14 daily_stats aggregate). */
data class SongPlayCount(val songId: Long, val plays: Int)

@Dao
interface DailyStatsDao {
    /**
     * Per-song lifetime play counts aggregated in SQL (browse sort-by-plays), so browse never
     * loads the whole daily_stats table (§21.1). Global rows (songId NULL) are excluded.
     */
    @Query(
        "SELECT songId, SUM(plays) AS plays FROM daily_stats WHERE songId IS NOT NULL GROUP BY songId",
    )
    fun observePlayCountsBySong(): Flow<List<SongPlayCount>>

    @Query("SELECT * FROM daily_stats ORDER BY date")
    fun observeAll(): Flow<List<DailyStat>>

    @Query("SELECT * FROM daily_stats WHERE date = :date")
    suspend fun getByDate(date: String): List<DailyStat>

    @Query("DELETE FROM daily_stats WHERE date = :date")
    suspend fun deleteByDate(date: String)

    @Insert
    suspend fun insertAll(stats: List<DailyStat>)
}
