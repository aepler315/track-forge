package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class MiniPlayerTest {

    @Test
    fun `visible only with a song and not on now playing`() {
        assertThat(MiniPlayer.visible(hasCurrentSong = false, route = "songs")).isFalse()
        assertThat(MiniPlayer.visible(hasCurrentSong = true, route = MiniPlayer.ROUTE_NOW_PLAYING)).isFalse()
        assertThat(MiniPlayer.visible(hasCurrentSong = true, route = "songs")).isTrue()
        assertThat(MiniPlayer.visible(hasCurrentSong = true, route = "settings")).isTrue()
        assertThat(MiniPlayer.visible(hasCurrentSong = true, route = null)).isTrue()
    }

    @Test
    fun `progress clamps and treats empty duration as zero`() {
        assertThat(MiniPlayer.progress(0, 0)).isEqualTo(0f)
        assertThat(MiniPlayer.progress(50, 0)).isEqualTo(0f)
        assertThat(MiniPlayer.progress(25, 100)).isEqualTo(0.25f)
        assertThat(MiniPlayer.progress(-10, 100)).isEqualTo(0f)
        assertThat(MiniPlayer.progress(150, 100)).isEqualTo(1f)
    }

    @Test
    fun `badge follows section 10 truth table`() {
        assertThat(MiniPlayer.badge("MAIN", stemsAltered = false)).isNull()
        assertThat(MiniPlayer.badge("MAIN", stemsAltered = true)).isNull()
        assertThat(MiniPlayer.badge("INST", stemsAltered = false)).isEqualTo("INST")
        assertThat(MiniPlayer.badge("STEMS", stemsAltered = false)).isNull()
        assertThat(MiniPlayer.badge("STEMS", stemsAltered = true)).isEqualTo("STEMS")
    }

    @Test
    fun `swipe tap and up expand, horizontal stops, down ignored`() {
        assertThat(MiniPlayer.swipe(0f, 0f)).isEqualTo(MiniPlayer.Swipe.Expand)
        assertThat(MiniPlayer.swipe(2f, -8f)).isEqualTo(MiniPlayer.Swipe.Expand)
        assertThat(MiniPlayer.swipe(0f, -40f)).isEqualTo(MiniPlayer.Swipe.Expand)
        assertThat(MiniPlayer.swipe(80f, 4f)).isEqualTo(MiniPlayer.Swipe.Stop)
        assertThat(MiniPlayer.swipe(-80f, 4f)).isEqualTo(MiniPlayer.Swipe.Stop)
        assertThat(MiniPlayer.swipe(0f, 40f)).isEqualTo(MiniPlayer.Swipe.Ignore)
    }

    /** [R21.3-47] indicator truth table, one case per §10 row [R10-11], with [R10-14] descriptions. */
    @ParameterizedTest(name = "{0} altered={1} fellBack={2} -> badge={3} dot={4}")
    @CsvSource(
        nullValues = ["-"],
        value = [
            // mode, stemsAltered, fellBackToMain, badge, hollowDot
            "MAIN,  false, false, -,     false",
            "MAIN,  true,  false, -,     false",
            "INST,  false, false, INST,  false",
            "INST,  true,  false, INST,  false",
            "STEMS, false, false, -,     false",
            "STEMS, true,  false, STEMS, false",
            "INST,  false, true,  -,     true",
            "STEMS, false, true,  -,     true",
            "STEMS, true,  true,  -,     true",
            "MAIN,  false, true,  -,     false",
        ],
    )
    fun `indicator truth table`(mode: String, altered: Boolean, fellBack: Boolean, badge: String?, dot: Boolean) {
        val got = MiniPlayer.indicator(mode, altered, fellBack)
        assertThat(got.badge).isEqualTo(badge)
        assertThat(got.fallbackDot).isEqualTo(dot)
        // No state by colour or shape alone: something visible always has a description.
        assertThat(got.stateDescription).isNotEmpty()
        if (got.badge != null || got.fallbackDot) {
            assertThat(got.contentDescription).isNotEmpty()
        } else {
            assertThat(got.contentDescription).isNull()
        }
        if (dot) assertThat(got.stateDescription).contains("playing Main")
        // The badge text never disagrees with the legacy accessor when nothing fell back.
        if (!fellBack) assertThat(got.badge).isEqualTo(MiniPlayer.badge(mode, altered))
    }

    @Test
    fun `every visible state has its own state description`() {
        val states = listOf(
            MiniPlayer.indicator("MAIN", false),
            MiniPlayer.indicator("INST", false),
            MiniPlayer.indicator("STEMS", false),
            MiniPlayer.indicator("STEMS", true),
            MiniPlayer.indicator("INST", false, fellBackToMain = true),
            MiniPlayer.indicator("STEMS", false, fellBackToMain = true),
        )
        assertThat(states.map { it.stateDescription }.toSet()).hasSize(states.size)
    }
}
