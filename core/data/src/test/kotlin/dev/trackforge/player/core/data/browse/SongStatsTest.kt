package dev.trackforge.player.core.data.browse

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.PlayEvent
import org.junit.jupiter.api.Test

class SongStatsTest {

    @Test
    fun `empty events are zeros`() {
        val s = SongStats.summarize(emptyList())
        assertThat(s.plays).isEqualTo(0)
        assertThat(s.listens).isEqualTo(0)
        assertThat(s.skips).isEqualTo(0)
        assertThat(s.msListened).isEqualTo(0L)
        assertThat(s.lastStartedAt).isNull()
        assertThat(SongStats.rows(s).toMap()["Time listened"]).isEqualTo("0:00")
        assertThat(SongStats.rows(s).toMap()).doesNotContainKey("Last played")
    }

    @Test
    fun `summarize counts completed skips and last play`() {
        val events = listOf(
            PlayEvent(id = 1, songId = 9, startedAt = 1_000, msListened = 60_000, completed = true),
            PlayEvent(
                id = 2,
                songId = 9,
                startedAt = 5_000,
                msListened = 10_000,
                completed = false,
                skippedAtMs = 10_000,
            ),
            PlayEvent(id = 3, songId = 9, startedAt = 3_000, msListened = 120_000, completed = true),
        )
        val s = SongStats.summarize(events)
        assertThat(s.listens).isEqualTo(3)
        assertThat(s.plays).isEqualTo(2)
        assertThat(s.skips).isEqualTo(1)
        assertThat(s.msListened).isEqualTo(190_000L)
        assertThat(s.lastStartedAt).isEqualTo(5_000L)
        assertThat(SongStats.formatListened(190_000)).isEqualTo("3:10")
        assertThat(SongStats.formatTimestamp(0)).isEqualTo("1970-01-01 00:00")
    }

    @Test
    fun `go to album needs a non-blank album tag`() {
        assertThat(SongStats.canGoToAlbum(null)).isFalse()
        assertThat(SongStats.canGoToAlbum("  ")).isFalse()
        assertThat(SongStats.canGoToAlbum("City of Evil")).isTrue()
    }
}
