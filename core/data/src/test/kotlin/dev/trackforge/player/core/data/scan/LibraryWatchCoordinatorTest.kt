package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryWatchCoordinatorTest {

    @Test
    fun `burst of events becomes one scan after debounce`() = runTest {
        var scans = 0
        val coordinator = LibraryWatchCoordinator(
            scan = { scans++ },
            debounceMs = WatchPolicy.DEBOUNCE_MS,
            scope = this,
        )
        coordinator.onEvent()
        coordinator.onEvent()
        coordinator.onEvent()
        advanceTimeBy(WatchPolicy.DEBOUNCE_MS - 1)
        runCurrent()
        assertThat(scans).isEqualTo(0)
        advanceTimeBy(1)
        runCurrent()
        assertThat(scans).isEqualTo(1)
    }

    @Test
    fun `a later event resets the debounce window`() = runTest {
        var scans = 0
        val coordinator = LibraryWatchCoordinator(
            scan = { scans++ },
            debounceMs = WatchPolicy.DEBOUNCE_MS,
            scope = this,
        )
        coordinator.onEvent()
        advanceTimeBy(1_000)
        coordinator.onEvent()
        advanceTimeBy(WatchPolicy.DEBOUNCE_MS - 1)
        runCurrent()
        assertThat(scans).isEqualTo(0)
        advanceTimeBy(1)
        runCurrent()
        assertThat(scans).isEqualTo(1)
    }

    @Test
    fun `cancel drops a pending scan`() = runTest {
        var scans = 0
        val coordinator = LibraryWatchCoordinator(
            scan = { scans++ },
            debounceMs = WatchPolicy.DEBOUNCE_MS,
            scope = this,
        )
        coordinator.onEvent()
        advanceTimeBy(200)
        coordinator.cancel()
        advanceTimeBy(WatchPolicy.DEBOUNCE_MS)
        runCurrent()
        assertThat(scans).isEqualTo(0)
    }
}
