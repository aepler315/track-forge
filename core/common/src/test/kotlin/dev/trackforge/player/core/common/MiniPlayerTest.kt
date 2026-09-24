package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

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
}
