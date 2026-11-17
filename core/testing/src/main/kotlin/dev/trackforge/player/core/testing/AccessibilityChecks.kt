package dev.trackforge.player.core.testing

import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.checkRoboAccessibility

/**
 * Automated accessibility checks for a Compose screen (§18.9 [R18.9-07], §21.3 [R21.3-52]).
 *
 * Two layers, both failing the test:
 * 1. Semantics checks that cannot skip: every enabled clickable node has a text or content
 *    description, and a touch target of at least 48 x 48 dp (§18.9 [R18.9-04]).
 * 2. Google's Accessibility Test Framework (ATF, `AccessibilityCheckPreset.LATEST`) over the
 *    rendered view hierarchy, through Roborazzi, at ERROR level: labels, touch targets, text and
 *    image contrast, duplicate clickable bounds, traversal order.
 *
 * ATF needs Robolectric SDK >= 34 and `@GraphicsMode(GraphicsMode.Mode.NATIVE)`; Roborazzi would
 * silently skip otherwise, so this fails fast below SDK 34 instead. AndroidX's own
 * `ui-test-junit4-accessibility` needs Compose 1.8 and is not used (BN-416).
 */
@OptIn(ExperimentalRoborazziApi::class)
fun ComposeTestRule.assertAccessibilityChecks(minTouchTargetDp: Float = 48f) {
    check(Build.VERSION.SDK_INT >= 34) {
        "Accessibility checks need Robolectric SDK >= 34 (got ${Build.VERSION.SDK_INT}); add @Config(sdk = [34])"
    }
    waitForIdle()
    val root = onRoot(useUnmergedTree = false).fetchSemanticsNode()
    val problems = semanticsProblems(root, minTouchTargetDp)
    check(problems.isEmpty()) { "Accessibility semantics problems:\n" + problems.joinToString("\n") }
    onRoot().checkRoboAccessibility(
        roborazziATFAccessibilityCheckOptions = RoborazziATFAccessibilityCheckOptions(
            checker = RoborazziATFAccessibilityChecker(),
            failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Error,
        ),
    )
}

/** The pure part of layer 1, exposed for unit tests of the check itself. */
fun semanticsProblems(root: SemanticsNode, minTouchTargetDp: Float = 48f): List<String> {
    val problems = mutableListOf<String>()
    val density = root.layoutInfo.density.density
    fun visit(node: SemanticsNode) {
        val config = node.config
        val clickable = config.getOrNull(SemanticsActions.OnClick) != null
        val disabled = config.contains(SemanticsProperties.Disabled)
        val hidden = config.contains(SemanticsProperties.InvisibleToUser)
        if (clickable && !disabled && !hidden) {
            val label = buildList {
                config.getOrNull(SemanticsProperties.ContentDescription)?.let { addAll(it) }
                config.getOrNull(SemanticsProperties.Text)?.let { texts -> addAll(texts.map { it.text }) }
                // A merged clickable row takes its children's labels.
                node.children.forEach { child ->
                    child.config.getOrNull(SemanticsProperties.ContentDescription)?.let { addAll(it) }
                    child.config.getOrNull(SemanticsProperties.Text)?.let { texts -> addAll(texts.map { it.text }) }
                }
            }.filter { it.isNotBlank() }
            if (label.isEmpty()) problems += "node ${node.id}: clickable without a label"
            val bounds = node.touchBoundsInRoot
            val widthDp = bounds.width / density
            val heightDp = bounds.height / density
            if (widthDp + 0.5f < minTouchTargetDp || heightDp + 0.5f < minTouchTargetDp) {
                problems += "node ${node.id} ${label.firstOrNull().orEmpty()}: touch target " +
                    "%.1f x %.1f dp < %.0f dp".format(widthDp, heightDp, minTouchTargetDp)
            }
        }
        node.children.forEach(::visit)
    }
    visit(root)
    return problems
}
