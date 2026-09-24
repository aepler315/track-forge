package dev.trackforge.player.core.data.stats

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import java.time.LocalDate
import java.time.ZoneId

/**
 * Nightly §14 rollup: rebuilds yesterday's (and today's partial, so dashboards aren't a day
 * stale) daily_stats from play_events. Both rebuilds are idempotent, so retries are safe.
 */
@HiltWorker
class RollupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val statsRepository: StatsRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        for (date in listOf(today.minusDays(1), today)) {
            statsRepository.rollupDay(
                date = date.toString(),
                windowStartMs = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                windowEndMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            )
        }
        Result.success()
    } catch (e: Exception) {
        Timber.e(e, "Stats rollup failed")
        Result.retry()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "trackforge_stats_rollup"
    }
}
