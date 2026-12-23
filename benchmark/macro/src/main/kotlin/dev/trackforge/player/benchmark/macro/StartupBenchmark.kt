package dev.trackforge.player.benchmark.macro

import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The trivial benchmark of the macro skeleton (BN-417): cold start of the debug app to its first
 * frame. It proves the harness; the §21.1 cold-start gate is measured on REF-P on a release-like
 * build.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun coldStart() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = 3,
        startupMode = StartupMode.COLD,
    ) {
        pressHome()
        startActivityAndWait()
    }

    private companion object {
        /** The app's debug applicationId (`dev.TrackForge.player` + `.debug`). */
        const val TARGET_PACKAGE = "dev.TrackForge.player.debug"
    }
}
