package dev.trackforge.player.feature.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.scan.ScanDryRunPreview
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

    /** R18.0-01 (BN-262): first launch opens Setup until it is finished or skipped. */
    @Test
    fun `setup opens by itself only with no main root and setup never completed`() {
        val main = Root(type = RootType.MAIN, treeUri = "content://t/main")
        assertThat(SetupFlow.shouldAutoOpen(emptyList(), setupCompleted = "")).isTrue()
        assertThat(SetupFlow.shouldAutoOpen(emptyList(), setupCompleted = "false")).isTrue()
        assertThat(SetupFlow.shouldAutoOpen(emptyList(), setupCompleted = "true")).isFalse()
        assertThat(SetupFlow.shouldAutoOpen(listOf(main), setupCompleted = "")).isFalse()
        assertThat(SetupFlow.shouldAutoOpen(listOf(main.copy(enabled = false)), setupCompleted = "")).isTrue()
    }

    /** R18.0-03 (BN-262): a picked tree is previewed and committed only on confirm. */
    @Test
    fun `a picked tree waits for its dry-run preview before it can be confirmed`() {
        val picked = SetupFlow(step = SetupStep.VARIANTS).onPicked("content://inst", RootType.INSTRUMENTAL)
        assertThat(picked.pending?.preview).isNull()
        assertThat(picked.canConfirm).isFalse()
        // Continue is blocked while a pick is pending.
        assertThat(picked.next(true).step).isEqualTo(SetupStep.VARIANTS)

        val previewed = picked.onPreview("content://inst", ScanDryRunPreview(RootType.INSTRUMENTAL, included = 3, matched = 2, orphans = 1))
        assertThat(previewed.canConfirm).isTrue()
        val confirmed = previewed.onConfirmed()
        assertThat(confirmed.pending).isNull()
        assertThat(confirmed.variantsAdded).isEqualTo(1)
        assertThat(confirmed.mainAdded).isEqualTo(0)
    }

    @Test
    fun `a stale or failed preview cannot be confirmed and cancel commits nothing`() {
        val picked = SetupFlow().onPicked("content://b", RootType.MAIN)
        // A late preview for an earlier pick is ignored.
        assertThat(picked.onPreview("content://a", ScanDryRunPreview(RootType.MAIN, included = 9)).pending?.preview).isNull()
        val failed = picked.onPreview("content://b", ScanDryRunPreview(RootType.MAIN, error = "gone"))
        assertThat(failed.canConfirm).isFalse()
        val cancelled = failed.onCancelled()
        assertThat(cancelled.pending).isNull()
        assertThat(cancelled.mainAdded).isEqualTo(0)
        assertThat(SetupFlow().onConfirmed()).isEqualTo(SetupFlow())
    }

    @Test
    fun `preview lines say matched and orphans for variants and include-exclude counts`() {
        val variant = previewLines(ScanDryRunPreview(RootType.STEMS, included = 4, matched = 3, orphans = 1, ignoredFiles = 2, excludedDirs = 1))
        assertThat(variant).contains("3 matched / 1 orphans")
        assertThat(variant.last()).contains("2 files, 1 folders")
        val main = previewLines(ScanDryRunPreview(RootType.MAIN, included = 120))
        assertThat(main).containsExactly("120 audio files would be scanned.", "Nothing is excluded by your rules.").inOrder()
        assertThat(previewLines(ScanDryRunPreview(RootType.MAIN, rootExcluded = true)).first()).contains(".nomedia")
    }
}
