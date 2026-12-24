package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Now Playing seek bar seeks to where it is tapped (BN-282). Material3's Slider alone
 * reported the previous gesture's value for a down/up pair delivered together, so a quick tap
 * after a seek jumped back to that seek point (tf35: 3 of 14 adb taps).
 */
@RunWith(RobolectricTestRunner::class)
class SeekSliderTest {

    @get:Rule
    val rule = createComposeRule()

    private val durationMs = 12_000L

    private fun setUp(seeks: MutableList<Long>, direction: LayoutDirection = LayoutDirection.Ltr): (Long) -> Unit {
        var position by mutableLongStateOf(0L)
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                SeekSlider(
                    positionMs = position,
                    durationMs = durationMs,
                    onSeek = { seeks += it; position = it },
                    modifier = Modifier.width(320.dp).testTag("seek"),
                )
            }
        }
        return { position = it }
    }

    @Test
    fun underRtlTheBarStaysLeftToRightForDragsAndTapsAlike() {
        // R18.11-02: the seekbar is exempt from mirroring (BN-286). Before, the Slider mirrored
        // under RTL while the tap path (BN-282) did not, so a drag and a tap at the same x
        // sought to opposite ends.
        val seeks = mutableListOf<Long>()
        setUp(seeks, LayoutDirection.Rtl)
        rule.onNodeWithTag("seek").performTouchInput {
            swipe(Offset(width * 0.1f, centerY), Offset(width * 0.8f, centerY), durationMillis = 300)
        }
        rule.waitForIdle()
        assertThat(seeks.last()).isIn(near(0.8f))
        assertThat(seeks).isInOrder()

        seeks.clear()
        rule.onNodeWithTag("seek").performTouchInput { down(Offset(width * 0.2f, centerY)); up() }
        rule.waitForIdle()
        assertThat(seeks.single()).isIn(near(0.2f))
    }

    /** Within 4 % of the track, which starts and ends half a 16 dp thumb inside the 320 dp bar. */
    private fun near(fraction: Float): LongRange {
        val ms = ((fraction * 320 - 8) / (320 - 16) * durationMs).toLong()
        return (ms - 480L)..(ms + 480L)
    }

    @Test
    fun aQuickTapAfterAnEarlierSeekGoesToTheTappedPosition() {
        val seeks = mutableListOf<Long>()
        val playbackMovesTo = setUp(seeks)

        // An earlier user seek to 75 %, then playback moves on by itself.
        rule.onNodeWithTag("seek").performTouchInput { down(Offset(width * 0.75f, centerY)); up() }
        rule.waitForIdle()
        playbackMovesTo(10_000L)
        rule.waitForIdle()
        seeks.clear()

        // Down and up in one batch: the case the Slider's own tap path got wrong.
        rule.onNodeWithTag("seek").performTouchInput { down(Offset(width * 0.2f, centerY)); up() }
        rule.waitForIdle()

        assertThat(seeks).hasSize(1)
        assertThat(seeks.single()).isIn(near(0.2f))
    }

    @Test
    fun repeatedQuickTapsEachSeekToTheirOwnPosition() {
        val seeks = mutableListOf<Long>()
        setUp(seeks)
        val fractions = listOf(0.2f, 0.6f, 0.2f, 0.6f, 0.9f, 0.1f)
        for (f in fractions) {
            rule.onNodeWithTag("seek").performTouchInput { down(Offset(width * f, centerY)); up() }
            rule.waitForIdle()
        }
        assertThat(seeks).hasSize(fractions.size)
        seeks.zip(fractions).forEach { (ms, f) -> assertThat(ms).isIn(near(f)) }
    }

    @Test
    fun aDragStillScrubsThroughTheSlider() {
        val seeks = mutableListOf<Long>()
        setUp(seeks)
        rule.onNodeWithTag("seek").performTouchInput {
            swipe(Offset(width * 0.1f, centerY), Offset(width * 0.8f, centerY), durationMillis = 300)
        }
        rule.waitForIdle()
        assertThat(seeks.size).isGreaterThan(1)
        assertThat(seeks.last()).isIn(near(0.8f))
        assertThat(seeks).isInOrder()
    }

    @Test
    fun aTapNeverReachesTheSlidersOwnTapDetectorButADragDoes() {
        // The mechanism behind the fix: the up of a tap is consumed before the inner (Slider)
        // detector sees it, so that detector's stale-value tap path cannot run.
        var innerTaps = 0
        val seeks = mutableListOf<Long>()
        rule.setContent {
            Box(
                Modifier.size(300.dp, 48.dp).testTag("box")
                    .seekOnTap(durationMs) { seeks += it }
                    .pointerInput(Unit) { detectTapGestures(onTap = { innerTaps++ }) },
            )
        }
        rule.onNodeWithTag("box").performTouchInput { down(Offset(width * 0.5f, centerY)); up() }
        rule.waitForIdle()
        assertThat(innerTaps).isEqualTo(0)
        assertThat(seeks).hasSize(1)
        assertThat(seeks.single()).isIn(near(0.5f))

        rule.onNodeWithTag("box").performTouchInput {
            swipe(Offset(width * 0.1f, centerY), Offset(width * 0.9f, centerY), durationMillis = 300)
        }
        rule.waitForIdle()
        assertThat(seeks).hasSize(1)
    }

    @Test
    fun tapPositionMapsAcrossTheTrackBetweenTheThumbHalves() {
        assertThat(seekMsForTap(x = 2f, width = 404f, thumbPx = 4f, durationMs = 12_000L)).isEqualTo(0L)
        assertThat(seekMsForTap(x = 202f, width = 404f, thumbPx = 4f, durationMs = 12_000L)).isEqualTo(6_000L)
        assertThat(seekMsForTap(x = 402f, width = 404f, thumbPx = 4f, durationMs = 12_000L)).isEqualTo(12_000L)
        assertThat(seekMsForTap(x = -50f, width = 404f, thumbPx = 4f, durationMs = 12_000L)).isEqualTo(0L)
        assertThat(seekMsForTap(x = 999f, width = 404f, thumbPx = 4f, durationMs = 12_000L)).isEqualTo(12_000L)
    }
}
