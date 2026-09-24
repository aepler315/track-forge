package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import dev.trackforge.player.core.model.DailyStat
import kotlinx.coroutines.flow.Flow

@Dao
interface DailyStatsDao {
    @Query("SELECT * FROM daily_stats ORDER BY date")
    fun observeAll(): Flow<List<DailyStat>>

    @Query("SELECT * FROM daily_stats WHERE date = :date")
    suspend fun getByDate(date: String): List<DailyStat>

    @Query("DELETE FROM daily_stats WHERE date = :date")
    suspend fun deleteByDate(date: String)

    @Insert
    suspend fun insertAll(stats: List<DailyStat>)
}
