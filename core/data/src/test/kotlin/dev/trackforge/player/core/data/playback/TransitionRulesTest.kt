package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.TransitionPolicy
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class TransitionRulesTest {

    @Test
    fun `consecutive tracks of the same album are a gapless continuation`() {
        assertThat(TransitionRules.sameAlbumContinuation(song(1, trackNo = 3), song(2, trackNo = 4), shuffled = false))
            .isTrue()
    }

    @Test
    fun `non-consecutive, other folder, or shuffled are not continuations`() {
        assertThat(TransitionRules.sameAlbumContinuation(song(1, trackNo = 3), song(2, trackNo = 5), false)).isFalse()
        assertThat(
            TransitionRules.sameAlbumContinuation(song(1, trackNo = 3), song(2, trackNo = 4, folderId = 9), false),
        ).isFalse()
        assertThat(TransitionRules.sameAlbumContinuation(song(1, trackNo = 3), song(2, trackNo = 4), true)).isFalse()
        // Same title, different album → not a continuation (old title-only check said yes).
        assertThat(
            TransitionRules.sameAlbumContinuation(song(1, trackNo = 1), song(2, trackNo = 2, album = "Other"), false),
        ).isFalse()
    }

    @Test
    fun `disc rollover and untagged folder order count`() {
        assertThat(
            TransitionRules.sameAlbumContinuation(
                song(1, trackNo = 12, disc = 1),
                song(2, trackNo = 1, disc = 2),
                shuffled = false,
            ),
        ).isTrue()
        assertThat(
            TransitionRules.sameAlbumContinuation(
                song(1, trackNo = null, fileName = "01.flac"),
                song(2, trackNo = null, fileName = "02.flac"),
                shuffled = false,
            ),
        ).isTrue()
    }

    @Test
    fun `cue siblings always qualify`() {
        val a = song(1, trackNo = 1).copy(isCueChild = true, cueSourceSongId = 50)
        val b = song(2, trackNo = 7).copy(isCueChild = true, cueSourceSongId = 50)
        assertThat(TransitionRules.sameAlbumContinuation(a, b, shuffled = true)).isTrue()
    }

    @Test
    fun `automatic advance while shuffled uses shuffle-advance`() {
        assertThat(TransitionRules.automaticKind(ShuffleMode.OFF)).isEqualTo(TransitionPolicy.Kind.NaturalEnd)
        assertThat(TransitionRules.automaticKind(ShuffleMode.ALBUM_BLOCKS))
            .isEqualTo(TransitionPolicy.Kind.ShuffleAdvance)
        val settings = TransitionPolicy.Settings(crossfadeShuffleSec = 4, crossfadeNaturalSec = 2)
        val xf = TransitionRules.crossfadeMs(
            TransitionPolicy.Kind.ShuffleAdvance,
            settings,
            song(1, trackNo = 1),
            song(2, trackNo = 9, album = "B"),
            shuffled = true,
        )
        assertThat(xf).isEqualTo(4_000L)
    }

    private fun song(
        id: Long,
        trackNo: Int?,
        disc: Int? = null,
        folderId: Long = 1,
        album: String = "A",
        fileName: String = "$id.flac",
    ) = Song(
        id = id,
        folderId = folderId,
        normKey = "k/$id",
        fileName = fileName,
        docUri = "content://$id",
        title = "T$id",
        artist = "Artist",
        albumArtist = null,
        album = album,
        trackNo = trackNo,
        discNo = disc,
    )
}
