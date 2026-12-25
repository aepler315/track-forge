package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.trackforge.player.core.data.health.VariantCandidate
import dev.trackforge.player.core.data.health.VariantGap
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.testing.assertAccessibilityChecks
import dev.trackforge.player.core.testing.captureScreen
import dev.trackforge.player.core.testing.registerComponentActivity
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R18.4-11 / R18.4-12: at every size the title, seek bar and transport are whole, on screen, without scrolling. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowPlayingLayoutTest(private val cell: Cell) {

    data class Cell(val width: Int, val height: Int, val font: Float, val dark: Boolean = true) {
        override fun toString() = "${width}x${height}_font${font}_${if (dark) "dark" else "light"}"
    }

    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(
        TestRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    registerComponentActivity()
                    RuntimeEnvironment.setQualifiers("w${cell.width}dp-h${cell.height}dp-${if (cell.dark) "night" else "notnight"}")
                    RuntimeEnvironment.setFontScale(cell.font)
                    base.evaluate()
                }
            }
        },
    ).around(compose)

    private val song = Song(
        id = 1, folderId = 1, normKey = "k", fileName = "song.flac", docUri = "content://x",
        title = "Midnight Example", artist = "The Placeholders", albumArtist = null, album = "Sample Album", durationMs = 238_000,
    )
    private val state = NowPlayingUiState(
        currentSong = song, isPlaying = true, positionMs = 21_000, durationMs = 238_000, hasInstrumental = true,
        playingFrom = "Playing from The Placeholders", techReadout = "FLAC 24/44.1 → 24/44.1 · RG",
    )

    private fun show(practice: Boolean = false, ui: NowPlayingUiState = state, actions: NowPlayingActions = NowPlayingActions()) =
        compose.setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                NowPlayingLayout(
                    uiState = ui,
                    actions = actions,
                    showPractice = practice,
                    sleep = SleepState(),
                    showMinimize = true,
                    art = { Cover(song, it.clip(RoundedCornerShape(16.dp)).testTag("art")) },
                    practice = { modifier ->
                        LazyColumn(modifier.testTag("practice")) { items(40) { Text("Practice row $it") } }
                    },
                    seekBar = { Box(Modifier.testTag("seek")) { SeekSlider(ui.positionMs, ui.durationMs, {}) } },
                )
            }
        }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** Unclipped, so a control pushed past the edge shows as such. */
    private fun assertWhole(name: String, node: androidx.compose.ui.semantics.SemanticsNode, minHeightDp: Float) {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val top = node.positionInRoot.y
        assertWithMessage("$name top").that(top).isAtLeast(0f)
        assertWithMessage("$name bottom").that(top + node.size.height).isAtMost(root.bottom + 0.5f)
        val density = node.layoutInfo.density.density
        assertWithMessage("$name height").that(node.size.height / density).isAtLeast(minHeightDp)
    }

    private fun assertControlsWhole() {
        assertWhole("transport", compose.onNodeWithTag("transport").fetchSemanticsNode(), 64f)
        assertWhole("seek bar", compose.onNodeWithTag("seek").fetchSemanticsNode(), 40f)
        assertWhole("pill", compose.onNodeWithText("Main").fetchSemanticsNode(), 48f)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        if (cell.width < cell.height) {
            val play = compose.onNodeWithContentDescription("Pause").fetchSemanticsNode().boundsInRoot
            assertThat(play.center.x).isWithin(2f).of(root.center.x)
        }
    }

    @Test
    fun player() {
        show()
        assertControlsWhole()
        if (compose.onAllNodesWithTag("art").fetchSemanticsNodes().isNotEmpty()) {
            val art = bounds("art")
            assertThat(art.width).isWithin(1.5f).of(art.height)
            assertThat(art.overlaps(bounds("transport"))).isFalse()
        }
        // One of each: the old screen had two sleep timers and two jump-back buttons.
        assertThat(compose.onAllNodesWithContentDescription("Sleep timer").fetchSemanticsNodes().size).isAtMost(1)
        assertThat(compose.onAllNodesWithContentDescription("Jump back").fetchSemanticsNodes().size).isAtMost(1)
        compose.captureScreen("nowplaying/$cell")
        compose.assertAccessibilityChecks()
    }

    @Test
    fun practiceToolsTakeTheArtArea() {
        show(practice = true)
        assertControlsWhole()
        val density = compose.onRoot().fetchSemanticsNode().layoutInfo.density.density
        assertThat(bounds("practice").height / density).isAtLeast(120f)
        compose.captureScreen("nowplaying/practice_$cell")
    }

    @Test
    fun aMissingVariantExplainsItself() {
        val missing = mutableListOf<VariantMode>()
        val chosen = mutableListOf<VariantMode>()
        show(actions = NowPlayingActions(onVariant = { chosen += it }, onMissingVariant = { missing += it }))
        compose.onNodeWithText("Main").assertIsSelected()
        compose.onNodeWithText("Inst").performClick()
        compose.onNodeWithText("Stems").performClick()
        assertThat(chosen).containsExactly(VariantMode.INST)
        assertThat(missing).containsExactly(VariantMode.STEMS)
    }

    @Test
    fun gapDialogOffersSimilarNames() {
        val picked = mutableListOf<VariantCandidate>()
        val candidate = VariantCandidate(7, "The Placeholders/Midnight Example Karaoke.flac")
        compose.setContent {
            MaterialTheme {
                VariantGapDialog(
                    VariantGap(VariantMode.INST, VariantGap.Reason.NO_MATCH, "The Placeholders/01 Midnight Example (Instrumental)", listOf(candidate)),
                    onAttach = { picked += it }, onRescan = {}, onManageFolders = {}, onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("Scan again").assertExists()
        compose.onNodeWithText(candidate.relPath).performScrollTo().performClick()
        assertThat(picked).containsExactly(candidate)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cells(): List<Array<Any>> = listOf(
            Cell(360, 640, 1f), Cell(360, 640, 2f), Cell(360, 800, 1f), Cell(360, 800, 2f),
            Cell(411, 891, 1f), Cell(411, 891, 1f, dark = false),
            Cell(640, 360, 1f), Cell(640, 360, 2f), Cell(800, 360, 1f), Cell(1280, 800, 1f),
        ).map { arrayOf(it) }
    }
}
