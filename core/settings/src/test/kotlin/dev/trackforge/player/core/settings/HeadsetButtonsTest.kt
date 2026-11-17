package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class HeadsetButtonsTest {

    @Test
    fun `single click fires after the multi-click window`() {
        val d = HeadsetClickDecoder()
        assertThat(d.onKey(down = true, nowMs = 0)).isNull()
        assertThat(d.onKey(down = false, nowMs = 80)).isNull()
        assertThat(d.onWindowTick(400)).isNull()
        assertThat(d.onWindowTick(480)).isEqualTo(HeadsetGesture.SINGLE)
    }

    @Test
    fun `double click fires after the window`() {
        val d = HeadsetClickDecoder()
        d.onKey(true, 0); d.onKey(false, 50)
        d.onKey(true, 120); d.onKey(false, 170)
        assertThat(d.onWindowTick(570)).isEqualTo(HeadsetGesture.DOUBLE)
    }

    @Test
    fun `triple click fires immediately`() {
        val d = HeadsetClickDecoder()
        d.onKey(true, 0); d.onKey(false, 40)
        d.onKey(true, 80); d.onKey(false, 120)
        assertThat(d.onKey(true, 160)).isNull()
        assertThat(d.onKey(false, 200)).isEqualTo(HeadsetGesture.TRIPLE)
    }

    @Test
    fun `long press fires on hold tick and swallows the up`() {
        val d = HeadsetClickDecoder()
        d.onKey(true, 0)
        assertThat(d.onLongTick(499)).isNull()
        assertThat(d.onLongTick(500)).isEqualTo(HeadsetGesture.LONG)
        assertThat(d.onKey(false, 600)).isNull()
    }

    @Test
    fun `remap uses registry defaults when the stored value is garbage`() {
        val d = HeadsetClickDecoder()
        assertThat(d.actionFor(HeadsetGesture.SINGLE, "nope", "next", "previous", "none"))
            .isEqualTo(HeadsetAction.PLAY_PAUSE)
        assertThat(d.actionFor(HeadsetGesture.LONG, "play_pause", "next", "previous", "favorite"))
            .isEqualTo(HeadsetAction.FAVORITE)
        assertThat(HeadsetAction.parse("jump_back", HeadsetAction.NONE)).isEqualTo(HeadsetAction.JUMP_BACK)
    }

    @Test
    fun `no deadline while idle so nothing is scheduled`() {
        val d = HeadsetClickDecoder()
        assertThat(d.nextDeadline()).isNull()
    }

    @Test
    fun `deadline is the long-press threshold while held, then the click window, then none`() {
        val d = HeadsetClickDecoder(multiClickWindowMs = 400, longPressMs = 500)
        d.onKey(down = true, nowMs = 1_000)
        assertThat(d.nextDeadline()).isEqualTo(1_500)
        d.onKey(down = false, nowMs = 1_080)
        assertThat(d.nextDeadline()).isEqualTo(1_480)
        assertThat(d.onWindowTick(d.nextDeadline()!!)).isEqualTo(HeadsetGesture.SINGLE)
        assertThat(d.nextDeadline()).isNull()
    }

    @Test
    fun `deadline clears after a long press fires and after a triple click`() {
        val d = HeadsetClickDecoder(multiClickWindowMs = 400, longPressMs = 500)
        d.onKey(true, 0)
        assertThat(d.onLongTick(d.nextDeadline()!!)).isEqualTo(HeadsetGesture.LONG)
        assertThat(d.nextDeadline()).isNull()
        d.onKey(false, 700)
        assertThat(d.nextDeadline()).isNull()

        d.onKey(true, 1_000); d.onKey(false, 1_040)
        d.onKey(true, 1_080)
        // Second press is held: earliest of window (1_440) and long-press (1_580).
        assertThat(d.nextDeadline()).isEqualTo(1_440)
        d.onKey(false, 1_120)
        d.onKey(true, 1_160)
        assertThat(d.onKey(false, 1_200)).isEqualTo(HeadsetGesture.TRIPLE)
        assertThat(d.nextDeadline()).isNull()
    }
}
