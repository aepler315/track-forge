package dev.trackforge.player.feature.folders

import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType

/**
 * §18.0 first-run Setup steps (R18.0-01..05, BN-214). Pure state: [SetupViewModel] drives it and
 * the screen renders [step].
 *
 * WELCOME explains MAIN / Instrumentals / Stems and picks the main folder(s) through SAF.
 * VARIANTS is optional (Instrumentals / Stems roots, or Skip). SCANNING shows the progress banner
 * while browse stays usable; DONE is the completion card. Setup can be left at any step.
 */
enum class SetupStep { WELCOME, VARIANTS, SCANNING, DONE }

data class SetupFlow(
    val step: SetupStep = SetupStep.WELCOME,
    /** Main roots added during this run (the user may pick more than one). */
    val mainAdded: Int = 0,
    val variantsAdded: Int = 0,
    /** A scan was observed running after the last root was added. */
    val sawScan: Boolean = false,
) {
    /** A MAIN tree was granted and added: offer more MAIN trees or move on. */
    fun onMainAdded(): SetupFlow = copy(mainAdded = mainAdded + 1)

    /** Continue from WELCOME: only once at least one enabled MAIN root exists. */
    fun next(hasMainRoot: Boolean): SetupFlow = when (step) {
        SetupStep.WELCOME -> if (hasMainRoot) copy(step = SetupStep.VARIANTS) else this
        SetupStep.VARIANTS -> copy(step = SetupStep.SCANNING, sawScan = false)
        SetupStep.SCANNING, SetupStep.DONE -> this
    }

    fun onVariantAdded(): SetupFlow = copy(variantsAdded = variantsAdded + 1)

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
    }
}
