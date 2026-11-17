package dev.trackforge.player.feature.folders

import dev.trackforge.player.core.data.scan.ScanDryRunPreview
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType

/**
 * §18.0 first-run Setup steps (R18.0-01..05, BN-214). Pure state: [SetupViewModel] drives it and
 * the screen renders [step].
 *
 * WELCOME explains MAIN / Instrumentals / Stems and picks the main folder(s) through SAF.
 * VARIANTS is optional (Instrumentals / Stems roots, or Skip). SCANNING shows the progress banner
 * while browse stays usable; DONE is the completion card. Setup can be left at any step.
 *
 * [R18.0-03] (BN-262): a picked tree is not committed at once. It is [pending] while a dry-run
 * preview runs ("N matched / N orphans" for a variant tree, include/exclude counts for a main
 * tree); only Confirm adds the root.
 */
enum class SetupStep { WELCOME, VARIANTS, SCANNING, DONE }

/** A picked tree awaiting confirmation; [preview] is null while the dry run is computing. */
data class PendingRoot(val treeUri: String, val type: RootType, val preview: ScanDryRunPreview? = null)

data class SetupFlow(
    val step: SetupStep = SetupStep.WELCOME,
    /** Main roots added during this run (the user may pick more than one). */
    val mainAdded: Int = 0,
    val variantsAdded: Int = 0,
    /** A scan was observed running after the last root was added. */
    val sawScan: Boolean = false,
    val pending: PendingRoot? = null,
) {
    /** A MAIN tree was granted and added: offer more MAIN trees or move on. */
    fun onMainAdded(): SetupFlow = copy(mainAdded = mainAdded + 1)

    /** Continue from WELCOME: only once at least one enabled MAIN root exists. */
    fun next(hasMainRoot: Boolean): SetupFlow = when {
        pending != null -> this
        step == SetupStep.WELCOME -> if (hasMainRoot) copy(step = SetupStep.VARIANTS) else this
        step == SetupStep.VARIANTS -> copy(step = SetupStep.SCANNING, sawScan = false)
        else -> this
    }

    fun onVariantAdded(): SetupFlow = copy(variantsAdded = variantsAdded + 1)

    /** A tree was picked: hold it for the dry-run preview (R18.0-03). */
    fun onPicked(treeUri: String, type: RootType): SetupFlow = copy(pending = PendingRoot(treeUri, type))

    /** The dry run finished; ignored when the user already cancelled or picked another tree. */
    fun onPreview(treeUri: String, preview: ScanDryRunPreview): SetupFlow =
        if (pending?.treeUri == treeUri) copy(pending = pending.copy(preview = preview)) else this

    /** Confirm is possible once the preview is in and the tree could be read. */
    val canConfirm: Boolean get() = pending?.preview?.let { it.error == null } == true

    /** Confirmed: the pending root is committed and counted. */
    fun onConfirmed(): SetupFlow {
        val root = pending ?: return this
        val cleared = copy(pending = null)
        return if (root.type == RootType.MAIN) cleared.onMainAdded() else cleared.onVariantAdded()
    }

    fun onCancelled(): SetupFlow = copy(pending = null)

    /** Scan state from WorkManager: SCANNING ends once a scan ran (or none was needed) and stopped. */
    fun onScanState(scanning: Boolean): SetupFlow = when {
        step != SetupStep.SCANNING -> this
        scanning -> copy(sawScan = true)
        else -> copy(step = SetupStep.DONE)
    }

    companion object {
        /** R18.0-01: Setup applies when no enabled MAIN root exists. */
        fun hasEnabledMain(roots: List<Root>): Boolean =
            roots.any { it.type == RootType.MAIN && it.enabled && !it.removed }

        /**
         * R18.0-01 (BN-262): opens by itself on launch when no enabled MAIN root exists and Setup
         * was never finished or skipped ([setupCompleted] = the `setup.completed` value). After a
         * skip, the empty states and Settings → Run setup again lead back to it.
         */
        fun shouldAutoOpen(roots: List<Root>, setupCompleted: String): Boolean =
            !hasEnabledMain(roots) && setupCompleted != "true"
    }
}
