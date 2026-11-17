package dev.trackforge.player.feature.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import org.junit.jupiter.api.Test

/** §18.0 Setup steps (BN-214). */
class SetupFlowTest {

    @Test
    fun `welcome needs an enabled main root before it continues`() {
        val start = SetupFlow()
        assertThat(start.next(hasMainRoot = false).step).isEqualTo(SetupStep.WELCOME)
        val added = start.onMainAdded().onMainAdded()
        assertThat(added.mainAdded).isEqualTo(2)
        assertThat(added.next(hasMainRoot = true).step).isEqualTo(SetupStep.VARIANTS)
    }

    @Test
    fun `variants step is optional and leads to the scan`() {
        val variants = SetupFlow(step = SetupStep.VARIANTS)
        assertThat(variants.next(hasMainRoot = true).step).isEqualTo(SetupStep.SCANNING)
        assertThat(variants.onVariantAdded().next(true).step).isEqualTo(SetupStep.SCANNING)
        // Entering the scan step with the chain already idle goes straight to the card (emulator find).
        assertThat(variants.next(true).onScanState(scanning = false).step).isEqualTo(SetupStep.DONE)
        assertThat(variants.next(true).onScanState(scanning = true).step).isEqualTo(SetupStep.SCANNING)
    }

    @Test
    fun `scanning ends when the scan chain is idle`() {
        val scanning = SetupFlow(step = SetupStep.SCANNING)
        val running = scanning.onScanState(scanning = true)
        assertThat(running.step).isEqualTo(SetupStep.SCANNING)
        assertThat(running.sawScan).isTrue()
        assertThat(running.onScanState(scanning = false).step).isEqualTo(SetupStep.DONE)
        // Scan updates outside the scan step change nothing.
        assertThat(SetupFlow().onScanState(true)).isEqualTo(SetupFlow())
        assertThat(SetupFlow(step = SetupStep.DONE).next(true).step).isEqualTo(SetupStep.DONE)
    }

    @Test
    fun `setup applies only without an enabled main root`() {
        fun root(type: RootType, enabled: Boolean = true, removed: Boolean = false) =
            Root(type = type, treeUri = "content://t/$type", sortOrder = 0, enabled = enabled, removed = removed)
        assertThat(SetupFlow.hasEnabledMain(emptyList())).isFalse()
        assertThat(SetupFlow.hasEnabledMain(listOf(root(RootType.INSTRUMENTAL)))).isFalse()
        assertThat(SetupFlow.hasEnabledMain(listOf(root(RootType.MAIN, enabled = false)))).isFalse()
        assertThat(SetupFlow.hasEnabledMain(listOf(root(RootType.MAIN, removed = true)))).isFalse()
        assertThat(SetupFlow.hasEnabledMain(listOf(root(RootType.MAIN)))).isTrue()
    }
}
