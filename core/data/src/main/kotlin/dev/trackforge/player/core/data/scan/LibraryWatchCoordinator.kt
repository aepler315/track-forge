package dev.trackforge.player.core.data.scan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/** Coalesces inotify / MediaStore bursts into one [ScanScheduler.scanNow] after [debounceMs]. */
internal class LibraryWatchCoordinator(
    private val scan: () -> Unit,
    private val debounceMs: Long = WatchPolicy.DEBOUNCE_MS,
    private val scope: CoroutineScope,
) {
    private val job = AtomicReference<Job?>(null)

    fun onEvent() {
        val next = scope.launch {
            delay(debounceMs)
            scan()
        }
        job.getAndSet(next)?.cancel()
    }

    fun cancel() {
        job.getAndSet(null)?.cancel()
    }
}
