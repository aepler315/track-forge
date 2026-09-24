package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SongRatingTest {

    @Test
    fun `clamp stays in 0 to 10`() {
        assertThat(SongRating.clamp(-3)).isEqualTo(0)
        assertThat(SongRating.clamp(11)).isEqualTo(10)
        assertThat(SongRating.clamp(7)).isEqualTo(7)
    }

    @Test
    fun `fill maps half-stars onto five glyphs`() {
        assertThat(SongRating.fill(1, 0)).isEqualTo(SongRating.Fill.EMPTY)
        assertThat(SongRating.fill(1, 1)).isEqualTo(SongRating.Fill.HALF)
        assertThat(SongRating.fill(1, 2)).isEqualTo(SongRating.Fill.FULL)
        assertThat(SongRating.fill(4, 7)).isEqualTo(SongRating.Fill.HALF)
        assertThat(SongRating.fill(5, 7)).isEqualTo(SongRating.Fill.EMPTY)
        assertThat(SongRating.fill(5, 10)).isEqualTo(SongRating.Fill.FULL)
    }

    @Test
    fun `cycle full then half then clear`() {
        assertThat(SongRating.cycle(0, 3)).isEqualTo(6)
        assertThat(SongRating.cycle(6, 3)).isEqualTo(5)
        assertThat(SongRating.cycle(5, 3)).isEqualTo(0)
        assertThat(SongRating.cycle(10, 1)).isEqualTo(2)
    }
}
