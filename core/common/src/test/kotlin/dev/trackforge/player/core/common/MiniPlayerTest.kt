package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.util.stream.Stream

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

    /**
     * §21.3 [R21.3-47] indicator truth table, parameterized over every §10 [R10-11] row (and the
     * inputs that must not change a row). Every visible row carries content and state descriptions
     * ([R10-14]).
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("truthTable")
    fun `indicator follows the section 10 truth table`(
        row: String,
        mode: String,
        stemsAltered: Boolean,
        fellBack: Boolean,
        badge: String?,
        hollowDot: Boolean,
    ) {
        val got = MiniPlayer.indicator(mode, stemsAltered, fellBack)
        assertThat(got.badge).isEqualTo(badge)
        assertThat(got.hollowDot).isEqualTo(hollowDot)
        assertThat(got.visible).isEqualTo(badge != null || hollowDot)
        if (got.visible) {
            assertThat(got.contentDescription).isNotEmpty()
            assertThat(got.stateDescription).isNotEmpty()
        } else {
            assertThat(got.contentDescription).isNull()
            assertThat(got.stateDescription).isNull()
        }
        // The M1 text-only form agrees whenever the selected variant is playing.
        if (!fellBack) assertThat(MiniPlayer.badge(mode, stemsAltered)).isEqualTo(badge)
    }

    @Test
    fun `stems flat means faders, master, mute-solo and profile rules all neutral`() {
        assertThat(MiniPlayer.stemsDeviate(listOf(0f, 0f, 0f), anyMuteOrSolo = false, masterDb = 0f, profileRuleApplied = false)).isFalse()
        assertThat(MiniPlayer.stemsDeviate(emptyList(), anyMuteOrSolo = false, masterDb = 0f, profileRuleApplied = false)).isFalse()
        assertThat(MiniPlayer.stemsDeviate(listOf(0f, -3f), anyMuteOrSolo = false, masterDb = 0f, profileRuleApplied = false)).isTrue()
        assertThat(MiniPlayer.stemsDeviate(listOf(0f), anyMuteOrSolo = true, masterDb = 0f, profileRuleApplied = false)).isTrue()
        assertThat(MiniPlayer.stemsDeviate(listOf(0f), anyMuteOrSolo = false, masterDb = 1.5f, profileRuleApplied = false)).isTrue()
        assertThat(MiniPlayer.stemsDeviate(listOf(0f), anyMuteOrSolo = false, masterDb = 0f, profileRuleApplied = true)).isTrue()
    }

    @Test
    fun `fallback descriptions name the missing variant`() {
        assertThat(MiniPlayer.indicator("INST", false, fellBackToMain = true).contentDescription).contains("Instrumental")
        assertThat(MiniPlayer.indicator("STEMS", true, fellBackToMain = true).contentDescription).contains("Stems")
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

    companion object {
        @JvmStatic
        fun truthTable(): Stream<Arguments> = Stream.of(
            // row, mode, stemsAltered, fellBack, badge, hollowDot
            Arguments.of("Main", "MAIN", false, false, null, false),
            Arguments.of("Main (stems state irrelevant)", "MAIN", true, false, null, false),
            Arguments.of("Main (no variant to miss)", "MAIN", false, true, null, false),
            Arguments.of("Instrumental active", "INST", false, false, "INST", false),
            Arguments.of("Instrumental active (stems state irrelevant)", "INST", true, false, "INST", false),
            Arguments.of("Stems flat", "STEMS", false, false, null, false),
            Arguments.of("Stems deviate from flat", "STEMS", true, false, "STEMS", false),
            Arguments.of("Instrumental missing, fell back to Main", "INST", false, true, null, true),
            Arguments.of("Stems missing, fell back to Main", "STEMS", false, true, null, true),
            Arguments.of("Stems missing (altered mix irrelevant)", "STEMS", true, true, null, true),
        )
    }
}
