package dev.trackforge.player.core.data.stats

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StatsSchedulerTest {

    @Test
    fun `start enqueues a unique daily rollup and keeps an existing one`() {
        val workManager = mockk<WorkManager>(relaxed = true)
        StatsScheduler(workManager).start()
        verify {
            workManager.enqueueUniquePeriodicWork(
                RollupWorker.UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                any<PeriodicWorkRequest>(),
            )
        }
    }
}
