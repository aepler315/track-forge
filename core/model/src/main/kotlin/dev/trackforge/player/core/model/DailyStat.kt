package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Nightly rollup row (§4/§14): dashboards query these; drill-downs query play_events directly.
 * `songId = null` is the global (all-songs) row for that date. Rollup rewrites a date wholesale
 * (delete-then-insert), so rows carry a surrogate key rather than a composite PK — Room PKs
 * can't include the nullable songId.
 */
@Entity(tableName = "daily_stats", indices = [Index("date")])
data class DailyStat(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** ISO local date, "yyyy-MM-dd". */
    val date: String,
    val songId: Long?,
    val plays: Int,
    val msListened: Long,
    val skips: Int,
)
