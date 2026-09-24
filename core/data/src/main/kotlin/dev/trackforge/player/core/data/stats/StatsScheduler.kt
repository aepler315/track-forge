package dev.trackforge.player.core.data.stats

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Enqueues the nightly §14 [RollupWorker]. KEEP so a rebuild does not reset the cadence. */
@Singleton
class StatsScheduler @Inject constructor(
    private val workManager: WorkManager,
) {
    fun start() {
        val request = PeriodicWorkRequestBuilder<RollupWorker>(1, TimeUnit.DAYS).build()
        workManager.enqueueUniquePeriodicWork(
            RollupWorker.UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
