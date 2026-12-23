package dev.trackforge.player.core.testing

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

/**
 * The §21.3 [R21.3-52] screenshot matrix: compact / medium / expanded width x fontScale 1.0 / 2.0
 * x light / dark (12 cells). Widths sit inside the Material 3 window size classes the shell keys on
 * (§18.0a [R18.0a-02]): compact < 600 dp, medium 600-839 dp, expanded >= 840 dp.
 */
enum class WindowWidth(val widthDp: Int, val heightDp: Int) {
    /** A phone in portrait. */
    COMPACT(411, 891),

    /** A foldable's inner screen / small tablet in portrait. */
    MEDIUM(700, 960),

    /** A tablet in landscape. */
    EXPANDED(1280, 800),
}

data class ScreenshotSpec(val width: WindowWidth, val fontScale: Float, val dark: Boolean) {
    /** File-name-safe cell name, e.g. `medium_font2.0_dark`. */
    val cellName: String
        get() = "${width.name.lowercase()}_font${fontScale}_${if (dark) "dark" else "light"}"

    /** Robolectric qualifiers for the cell (fontScale is set separately). */
    val qualifiers: String
        get() = "w${width.widthDp}dp-h${width.heightDp}dp-${if (dark) "night" else "notnight"}"

    override fun toString(): String = cellName
}

object ScreenshotMatrix {
    val fontScales = listOf(1.0f, 2.0f)

    /** All 12 cells, in a stable order (parameterized test names depend on it). */
    val all: List<ScreenshotSpec> = WindowWidth.entries.flatMap { width ->
        fontScales.flatMap { scale -> listOf(false, true).map { dark -> ScreenshotSpec(width, scale, dark) } }
    }

    /** Where captures land, relative to the module directory Gradle runs unit tests in. */
    const val OUTPUT_DIR = "build/outputs/roborazzi"
}

/**
 * Applies a [ScreenshotSpec] before the activity launches. Order it outside the compose rule:
 * `RuleChain.outerRule(ScreenshotSpecRule(spec)).around(composeRule)`.
 */
class ScreenshotSpecRule(private val spec: ScreenshotSpec) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            registerComponentActivity()
            RuntimeEnvironment.setQualifiers(spec.qualifiers)
            RuntimeEnvironment.setFontScale(spec.fontScale)
            base.evaluate()
        }
    }
}

/**
 * Makes `createComposeRule()`'s host activity resolvable in modules whose merged test manifest
 * does not declare it (the app module merges its own manifest, not ui-test-manifest's).
 */
fun registerComponentActivity() {
    val app = RuntimeEnvironment.getApplication()
    Shadows.shadowOf(app.packageManager)
        .addActivityIfNotPresent(ComponentName(app.packageName, ComponentActivity::class.java.name))
}

/** [registerComponentActivity] as a rule, for tests that do not use [ScreenshotSpecRule]. */
class RegisterComponentActivityRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            registerComponentActivity()
            base.evaluate()
        }
    }
}

/**
 * Captures the whole composition to `build/outputs/roborazzi/<name>.png`.
 *
 * Captures are recorded on every run (the module's test task sets `roborazzi.test.record`), not
 * compared: goldens rendered on the Windows dev host do not match Linux CI rendering (BN-416).
 * Run with `-Ptrackforge.roborazzi.verify=true` against committed goldens to compare.
 */
fun ComposeTestRule.captureScreen(name: String) {
    onRoot().captureRoboImage("${ScreenshotMatrix.OUTPUT_DIR}/$name.png")
}
