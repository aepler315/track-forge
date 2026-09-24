package dev.trackforge.player.core.data.scan

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber

/** Runs [FolderScanner] on a WorkManager-managed background thread (§5). */
@HiltWorker
class ScanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val folderScanner: FolderScanner,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        folderScanner.scanAll()
        Result.success()
    } catch (e: Exception) {
        Timber.e(e, "Library scan failed")
        Result.failure()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "trackforge_library_scan"
    }
}
