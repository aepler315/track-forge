package dev.trackforge.player.core.data.browse

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.PlayEvent
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.util.Locale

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
    }

    @Test
    fun `last played is formatted in the device zone, not UTC`() {
        val utc = SongStats.formatTimestamp(0, ZoneId.of("UTC"), Locale.US)
        val pacific = SongStats.formatTimestamp(0, ZoneId.of("America/Los_Angeles"), Locale.US)
        // Epoch 0 is 1 Jan 1970 in UTC but still 31 Dec 1969 on the US west coast.
        assertThat(utc).contains("1970")
        assertThat(pacific).contains("1969")
        assertThat(pacific).contains("Dec")
        assertThat(utc).isNotEqualTo(pacific)
    }

    @Test
    fun `last played row uses the supplied zone and locale`() {
        val summary = SongStats.Summary(lastStartedAt = 0L)
        val tokyo = ZoneId.of("Asia/Tokyo")
        assertThat(SongStats.rows(summary, tokyo, Locale.US).toMap()["Last played"])
            .isEqualTo(SongStats.formatTimestamp(0L, tokyo, Locale.US))
        assertThat(SongStats.rows(summary, tokyo, Locale.GERMANY).toMap()["Last played"]).contains("1970")
    }

    @Test
    fun `go to album needs a non-blank album tag`() {
        assertThat(SongStats.canGoToAlbum(null)).isFalse()
        assertThat(SongStats.canGoToAlbum("  ")).isFalse()
        assertThat(SongStats.canGoToAlbum("City of Evil")).isTrue()
    }
}
