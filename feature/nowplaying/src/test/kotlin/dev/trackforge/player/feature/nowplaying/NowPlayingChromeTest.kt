package dev.trackforge.player.feature.nowplaying

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * §19.8 Now Playing rows and art gestures, §18.4 [R18.4-02]/[R18.4-07]/[R18.4-10], §18.9
 * [R18.9-08] haptics (BN-265).
 */
class NowPlayingChromeTest {

    private fun values(vararg overrides: Pair<String, String>): List<String> {
        val defaults = mapOf(
            "ui.npRating" to "true", "ui.npFavorite" to "true", "ui.npSecondaryRow" to "true",
            "ui.npQueuePeek" to "true", "ui.gestureArtSwipe" to "true", "ui.gestureDoubleTap" to "favorite",
            "ui.gestureLongPressMenu" to "true", "ui.haptics" to "true",
        ) + overrides
        return NowPlayingChrome.KEYS.map { defaults.getValue(it) }
    }

    @Test
    fun `registry defaults turn everything on with favorite on double-tap`() {
        assertThat(NowPlayingChrome.parse(values())).isEqualTo(NowPlayingChrome())
    }

    @Test
    fun `each row maps to its own field`() {
        val chrome = NowPlayingChrome.parse(
            values(
                "ui.npSecondaryRow" to "false",
                "ui.npQueuePeek" to "false",
                "ui.gestureArtSwipe" to "false",
                "ui.gestureDoubleTap" to "play_pause",
                "ui.gestureLongPressMenu" to "false",
                "ui.haptics" to "false",
            ),
        )
        assertThat(chrome.secondaryRow).isFalse()
        assertThat(chrome.queuePeek).isFalse()
        assertThat(chrome.artSwipe).isFalse()
        assertThat(chrome.doubleTap).isEqualTo(DoubleTapAction.PLAY_PAUSE)
        assertThat(chrome.longPressMenu).isFalse()
        assertThat(chrome.haptics).isFalse()
        assertThat(chrome.showRating).isTrue()
        assertThat(DoubleTapAction.parse("none")).isEqualTo(DoubleTapAction.NONE)
        assertThat(DoubleTapAction.parse("whatever")).isEqualTo(DoubleTapAction.FAVORITE)
    }

    @Test
    fun `lyrics overlay suspends art swipe, double-tap and long-press`() {
        val live = NowPlayingChrome().artGestures(lyricsShown = false)
        assertThat(live).isEqualTo(ArtGestures(swipe = true, doubleTap = DoubleTapAction.FAVORITE, longPressMenu = true, queuePeek = true))
        val suspended = NowPlayingChrome().artGestures(lyricsShown = true)
        assertThat(suspended.swipe).isFalse()
        assertThat(suspended.doubleTap).isEqualTo(DoubleTapAction.NONE)
        assertThat(suspended.longPressMenu).isFalse()
    }

    @Test
    fun `drags classify by dominant axis, threshold and enabled gestures`() {
        val all = NowPlayingChrome().artGestures(false)
        assertThat(NowPlayingChrome.classifyDrag(-200f, 10f, 100f, all)).isEqualTo(ArtDrag.NEXT)
        assertThat(NowPlayingChrome.classifyDrag(200f, -10f, 100f, all)).isEqualTo(ArtDrag.PREVIOUS)
        assertThat(NowPlayingChrome.classifyDrag(10f, -200f, 100f, all)).isEqualTo(ArtDrag.QUEUE_PEEK)
        assertThat(NowPlayingChrome.classifyDrag(10f, 200f, 100f, all)).isEqualTo(ArtDrag.NONE) // swipe down
        assertThat(NowPlayingChrome.classifyDrag(-50f, 0f, 100f, all)).isEqualTo(ArtDrag.NONE) // too short
        val noSwipe = NowPlayingChrome(artSwipe = false, queuePeek = false).artGestures(false)
        assertThat(NowPlayingChrome.classifyDrag(-200f, 0f, 100f, noSwipe)).isEqualTo(ArtDrag.NONE)
        assertThat(NowPlayingChrome.classifyDrag(0f, -200f, 100f, noSwipe)).isEqualTo(ArtDrag.NONE)
    }
}
