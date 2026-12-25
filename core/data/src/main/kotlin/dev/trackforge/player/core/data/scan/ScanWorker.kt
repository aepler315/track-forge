package dev.trackforge.player.core.data.scan

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/**
 * Runs [FolderScanner] on a WorkManager-managed background thread (§5). A user-initiated full
 * scan promotes itself to a foreground worker (FGS type dataSync, R5-14) with a progress
 * notification; every scan reports progress through [setProgress].
 *
 * Interrupted scans resume through the quick diff: commits are per folder, so a re-run skips
 * every file already written unchanged (BN-065).
 */
@HiltWorker
class ScanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val folderScanner: FolderScanner,
) : CoroutineWorker(context, params) {

    private var lastNotifiedAt = 0L

    override suspend fun doWork(): Result {
        val mode = ScanMode.fromName(inputData.getString(KEY_MODE))
        val foreground = inputData.getBoolean(KEY_FOREGROUND, false)
        if (foreground) promoteToForeground(null)
        return try {
            val report = folderScanner.scanAll(mode) { progress ->
                setProgress(
                    workDataOf(
                        PROGRESS_ROOT to progress.rootIndex,
                        PROGRESS_ROOTS to progress.rootCount,
                        PROGRESS_DONE to progress.done,
                        PROGRESS_TOTAL to progress.total,
                    ),
                )
                if (foreground) {
                    val now = System.currentTimeMillis()
                    if (now - lastNotifiedAt >= NOTIFY_INTERVAL_MS) {
                        lastNotifiedAt = now
                        promoteToForeground(progress)
                    }
                }
            }
            Timber.i(
                "Library scan (%s) done: %d tag reads, %d marked missing, %d moved, skipped roots %s",
                report.mode,
                report.tagReads,
                report.markedMissing,
                report.moved,
                report.skippedRoots,
            )
            // Skipped (unavailable) roots are not a failure: their rows are untouched by design.
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Library scan failed")
            Result.failure()
        }
    }

    private suspend fun promoteToForeground(progress: ScanProgress?) {
        try {
            setForeground(foregroundInfo(progress))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException (app in background on API 31+) or a
            // denied notification permission: the scan still runs, silently (R5-14).
            Timber.w(e, "Scan could not run in the foreground; continuing in the background")
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(null)

    // The dataSync type is declared on SystemForegroundService in the app manifest; module-level
    // lint cannot see the merged manifest (BN-084).
    @SuppressLint("SpecifyForegroundServiceType")
    private fun foregroundInfo(progress: ScanProgress?): ForegroundInfo {
        val context = applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager?.getNotificationChannel(CHANNEL_ID) == null) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Library scan", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Scanning music library")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (progress != null && progress.total > 0) {
            builder.setContentText(
                if (progress.readingDetails) {
                    "Songs are ready to play. Reading details: ${progress.done} / ${progress.total}"
                } else {
                    "Folder ${progress.rootIndex + 1} of ${progress.rootCount}: ${progress.done} / ${progress.total} files"
                },
            )
            builder.setProgress(progress.total, progress.done, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        val notification = builder.build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "trackforge_library_scan"
        const val TAG = "trackforge_library_scan"
        const val KEY_MODE = "mode"
        const val KEY_FOREGROUND = "foreground"
        const val PROGRESS_ROOT = "root"
        const val PROGRESS_ROOTS = "roots"
        const val PROGRESS_DONE = "done"
        const val PROGRESS_TOTAL = "total"
        private const val CHANNEL_ID = "library_scan"
        private const val NOTIFICATION_ID = 0x5CA9
        private const val NOTIFY_INTERVAL_MS = 750L
    }
}
