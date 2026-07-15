package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TransitionPolicyTest {

    private val base = TransitionPolicy.Settings(
        gapless = true,
        crossfadeManualSec = 3,
        crossfadeShuffleSec = 2,
        crossfadeNaturalSec = 5,
        skipCrossfadeOnGaplessAlbums = true,
    )

    @Test
    fun `natural end uses natural crossfade seconds`() {
        val ms = TransitionPolicy.crossfadeMs(
            kind = TransitionPolicy.Kind.NaturalEnd,
            settings = base,
            currentIsCueChild = false,
            nextIsCueChild = false,
            sameAlbumContinuation = false,
        )
        assertThat(ms).isEqualTo(5_000L)
    }

    @Test
    fun `manual skip uses manual crossfade`() {
        val ms = TransitionPolicy.crossfadeMs(
            kind = TransitionPolicy.Kind.Manual,
            settings = base,
            currentIsCueChild = false,
            nextIsCueChild = false,
            sameAlbumContinuation = false,
        )
        assertThat(ms).isEqualTo(3_000L)
    }

    @Test
    fun `album continuation suppresses crossfade`() {
        val ms = TransitionPolicy.crossfadeMs(
            kind = TransitionPolicy.Kind.NaturalEnd,
            settings = base,
            currentIsCueChild = false,
            nextIsCueChild = false,
            sameAlbumContinuation = true,
        )
        assertThat(ms).isEqualTo(0L)
    }

    @Test
    fun `cue child suppresses crossfade`() {
        val ms = TransitionPolicy.crossfadeMs(
            kind = TransitionPolicy.Kind.NaturalEnd,
            settings = base,
            currentIsCueChild = true,
            nextIsCueChild = false,
            sameAlbumContinuation = false,
        )
        assertThat(ms).isEqualTo(0L)
    }

    @Test
    fun `prepare lead is at least 10 seconds`() {
        assertThat(TransitionPolicy.prepareLeadMs(0)).isEqualTo(10_000L)
        assertThat(TransitionPolicy.prepareLeadMs(12_000)).isEqualTo(14_000L)
    }

    @Test
    fun `same album is case-insensitive`() {
        assertThat(TransitionPolicy.sameAlbumContinuation("City Of Evil", "city of evil")).isTrue()
        assertThat(TransitionPolicy.sameAlbumContinuation("A", "B")).isFalse()
        assertThat(TransitionPolicy.sameAlbumContinuation(null, "A")).isFalse()
    }
}
