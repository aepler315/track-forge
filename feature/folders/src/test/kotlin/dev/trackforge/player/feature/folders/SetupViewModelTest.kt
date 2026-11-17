package dev.trackforge.player.feature.folders

import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.scan.ScanDryRun
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.setup.SetupSummary
import dev.trackforge.player.core.data.setup.SetupSummaryRepository
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * §18.0 [R18.0-01] (BN-268): leaving Setup pops its destination and clears the ViewModel right
 * away; the `setup.completed` write started by [SetupViewModel.markCompleted] must still land, or
 * Setup opens by itself again on the next launch.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SetupViewModelTest {
    @BeforeEach fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `setup completed is written even when the ViewModel is cleared mid-write`() {
        val gate = CompletableDeferred<Unit>()
        val written = mutableMapOf<String, String>()
        val settings = mockk<SettingsRepository>(relaxed = true)
        coEvery { settings.setValue(any(), any()) } coAnswers {
            gate.await()
            written[firstArg()] = secondArg()
        }
        val library = mockk<LibraryRepository> { every { observeRoots() } returns flowOf(emptyList()) }
        val summary = mockk<SetupSummaryRepository> { every { observe() } returns flowOf(SetupSummary()) }
        val viewModel = SetupViewModel(library, mockk<ScanScheduler>(relaxed = true), summary, mockk<ScanDryRun>(relaxed = true), settings)

        viewModel.markCompleted()
        // What onCleared does when Setup's back-stack entry is destroyed.
        viewModel.viewModelScope.cancel()
        gate.complete(Unit)

        assertThat(written[SettingsKeys.SETUP_COMPLETED]).isEqualTo("true")
    }
}
