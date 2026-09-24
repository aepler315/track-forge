package dev.trackforge.player.core.data.scan

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import javax.inject.Inject
import javax.inject.Singleton

/** Enqueues an [ScanWorker] run, replacing any scan already queued/running (§19.1 Quick/Full rescan actions). */
@Singleton
class ScanScheduler @Inject constructor(
    private val workManager: WorkManager,
) {
    fun scanNow() {
        val request = OneTimeWorkRequestBuilder<ScanWorker>().build()
        workManager.enqueueUniqueWork(ScanWorker.UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}
