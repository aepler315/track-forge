package dev.trackforge.player.core.data.scan

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** §5 R5-13/R5-14 chaining policy and foreground flag of enqueued scans. */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class ScanSchedulerTest {

    private val workManager = mockk<WorkManager>(relaxed = true)
    private val scope = TestScope()
    private val scheduler = ScanScheduler(workManager, scope)

    private fun captured(): Pair<ExistingWorkPolicy, OneTimeWorkRequest> {
        val policy = slot<ExistingWorkPolicy>()
        val request = slot<OneTimeWorkRequest>()
        verify { workManager.enqueueUniqueWork(ScanWorker.UNIQUE_WORK_NAME, capture(policy), capture(request)) }
        return policy.captured to request.captured
    }

    @Test
    fun `background scans keep a running scan`() {
        scheduler.scanNow()
        val (policy, request) = captured()
        assertThat(policy).isEqualTo(ExistingWorkPolicy.KEEP)
        assertThat(request.workSpec.input.getString(ScanWorker.KEY_MODE)).isEqualTo("QUICK")
        assertThat(request.workSpec.input.getBoolean(ScanWorker.KEY_FOREGROUND, true)).isFalse()
    }

    @Test
    fun `user scans append behind the running one and only a user full scan is foreground`() {
        scheduler.scan(ScanMode.FULL, ScanTrigger.USER)
        val (policy, request) = captured()
        assertThat(policy).isEqualTo(ExistingWorkPolicy.APPEND_OR_REPLACE)
        assertThat(request.workSpec.input.getString(ScanWorker.KEY_MODE)).isEqualTo("FULL")
        assertThat(request.workSpec.input.getBoolean(ScanWorker.KEY_FOREGROUND, false)).isTrue()

        val quick = ScanScheduler.request(ScanMode.QUICK, ScanTrigger.USER)
        assertThat(quick.workSpec.input.getBoolean(ScanWorker.KEY_FOREGROUND, true)).isFalse()
        val backgroundFull = ScanScheduler.request(ScanMode.FULL, ScanTrigger.BACKGROUND)
        assertThat(backgroundFull.workSpec.input.getBoolean(ScanWorker.KEY_FOREGROUND, true)).isFalse()
    }

    @Test
    fun `a quick scan of a remote folder can ask for the foreground`() {
        scheduler.scan(ScanMode.QUICK, ScanTrigger.USER, foreground = true)
        val (_, request) = captured()
        assertThat(request.workSpec.input.getString(ScanWorker.KEY_MODE)).isEqualTo("QUICK")
        assertThat(request.workSpec.input.getBoolean(ScanWorker.KEY_FOREGROUND, false)).isTrue()
    }

    @Test
    fun `a burst of debounced requests enqueues one scan`() {
        repeat(5) { scheduler.scanDebounced(ScanMode.FULL, ScanTrigger.USER) }
        scope.advanceTimeBy(ScanScheduler.DEBOUNCE_MS - 1)
        scope.runCurrent()
        verify(exactly = 0) { workManager.enqueueUniqueWork(any<String>(), any(), any<OneTimeWorkRequest>()) }
        scope.advanceTimeBy(2)
        scope.runCurrent()
        verify(exactly = 1) { workManager.enqueueUniqueWork(any<String>(), any(), any<OneTimeWorkRequest>()) }
    }
}
