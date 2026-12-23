package dev.trackforge.player.feature.nowplaying

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §18.0a [R18.0a-03]: the mixer opens as a side sheet on medium and expanded widths. */
class MixerPresentationTest {

    @Test
    fun `bottom sheet on compact, side sheet from medium up`() {
        assertThat(MixerPresentation.forWidthDp(411f)).isEqualTo(MixerPresentation.BOTTOM_SHEET)
        assertThat(MixerPresentation.forWidthDp(599f)).isEqualTo(MixerPresentation.BOTTOM_SHEET)
        assertThat(MixerPresentation.forWidthDp(600f)).isEqualTo(MixerPresentation.SIDE_SHEET)
        assertThat(MixerPresentation.forWidthDp(1280f)).isEqualTo(MixerPresentation.SIDE_SHEET)
    }
}
