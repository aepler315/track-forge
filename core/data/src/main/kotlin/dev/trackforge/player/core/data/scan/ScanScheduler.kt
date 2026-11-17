package dev.trackforge.player.core.data.scan

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import javax.inject.Inject
import javax.inject.Singleton

/** Who asked for a scan — decides the §5 R5-13 chaining policy and the R5-14 foreground rule. */
enum class ScanTrigger {
    /** Launch, watcher and other automatic hints: enqueue with KEEP (never cancels a running scan). */
    BACKGROUND,

    /** The user (rescan actions, root/rule edits): appended behind the running scan. */
    USER,
}

/**
 * §5 [R5-13] all scans run in one unique WorkManager chain. Background quick scans enqueue with
 * KEEP; user-initiated scans append behind the running one (APPEND_OR_REPLACE, so a failed or
 * cancelled predecessor never poisons the chain). A running scan is never cancelled.
 */
@Singleton
class ScanScheduler @Inject constructor(
    private val workManager: WorkManager,
) {
    fun scan(mode: ScanMode = ScanMode.QUICK, trigger: ScanTrigger = ScanTrigger.BACKGROUND) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setInputData(
                workDataOf(
                    ScanWorker.KEY_MODE to mode.name,
                    // R5-14: only user-initiated full scans run as a foreground (dataSync) worker.
                    ScanWorker.KEY_FOREGROUND to (trigger == ScanTrigger.USER && mode == ScanMode.FULL),
                ),
            )
            .addTag(ScanWorker.TAG)
            .build()
        val policy = when (trigger) {
            ScanTrigger.BACKGROUND -> ExistingWorkPolicy.KEEP
            ScanTrigger.USER -> ExistingWorkPolicy.APPEND_OR_REPLACE
        }
        workManager.enqueueUniqueWork(ScanWorker.UNIQUE_WORK_NAME, policy, request)
    }

    /** Automatic quick scan (launch, watcher): KEEP. */
    fun scanNow() = scan(ScanMode.QUICK, ScanTrigger.BACKGROUND)
}
