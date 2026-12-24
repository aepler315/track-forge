package dev.trackforge.player.core.data.scan

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.trackforge.player.core.data.playback.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var pendingDebounced: Job? = null

    /**
     * [foreground]: R5-14 keeps user quick scans in the background, where Android stops a job after
     * ten minutes. The first scan of a remote folder reads every file over the network, so that
     * caller asks for a foreground run (BN-462).
     */
    fun scan(
        mode: ScanMode = ScanMode.QUICK,
        trigger: ScanTrigger = ScanTrigger.BACKGROUND,
        foreground: Boolean = trigger == ScanTrigger.USER && mode == ScanMode.FULL,
    ) {
        val policy = when (trigger) {
            ScanTrigger.BACKGROUND -> ExistingWorkPolicy.KEEP
            ScanTrigger.USER -> ExistingWorkPolicy.APPEND_OR_REPLACE
        }
        workManager.enqueueUniqueWork(ScanWorker.UNIQUE_WORK_NAME, policy, request(mode, trigger, foreground))
    }

    /**
     * Coalesces a burst of edits (tag-mask toggles) into one user scan after [delayMs]. Runs in
     * the application scope so leaving the screen inside the window never drops the rescan.
     */
    @Synchronized
    fun scanDebounced(mode: ScanMode, trigger: ScanTrigger, delayMs: Long = DEBOUNCE_MS) {
        pendingDebounced?.cancel()
        pendingDebounced = scope.launch {
            delay(delayMs)
            scan(mode, trigger)
        }
    }

    /** True while a scan in the unique chain is enqueued or running (§18.0 Setup scan step, BN-214). */
    fun observeScanning(): Flow<Boolean> =
        workManager.getWorkInfosForUniqueWorkFlow(ScanWorker.UNIQUE_WORK_NAME)
            .map { infos -> infos.any { !it.state.isFinished } }

    /** Automatic quick scan (launch, watcher): KEEP. */
    fun scanNow() = scan(ScanMode.QUICK, ScanTrigger.BACKGROUND)

    companion object {
        const val DEBOUNCE_MS = 1_500L

        internal fun request(
            mode: ScanMode,
            trigger: ScanTrigger,
            foreground: Boolean = trigger == ScanTrigger.USER && mode == ScanMode.FULL,
        ): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<ScanWorker>()
                .setInputData(
                    workDataOf(
                        ScanWorker.KEY_MODE to mode.name,
                        // R5-14: by default only user-initiated full scans run as a foreground (dataSync) worker.
                        ScanWorker.KEY_FOREGROUND to foreground,
                    ),
                )
                .addTag(ScanWorker.TAG)
                .build()
    }
}
