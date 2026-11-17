package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.SongAvailability
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

/** BN-215: the widget and media-session second line for a held unavailable row. */
class HeldRowPresentationTest {

    private val entry = QueueEntry(
        QueueItem(10, 1, 0, QueueItemSource.APPEND),
        Song(id = 1, folderId = 1, normKey = "1", fileName = "1.flac", docUri = "content://1", title = "T", artist = "A", albumArtist = null, album = null),
    )

    @Test
    fun `held row reads storage not available`() {
        val held = PlaybackSession(currentEntry = entry, currentUnavailable = SongAvailability.Reason.ROOT_UNAVAILABLE)
        assertThat(HeldRowPresentation.isHeld(held)).isTrue()
        assertThat(HeldRowPresentation.secondLine(held, "A")).isEqualTo("Storage not available")
    }

    @Test
    fun `ordinary rows keep their artist`() {
        val paused = PlaybackSession(currentEntry = entry)
        assertThat(HeldRowPresentation.isHeld(paused)).isFalse()
        assertThat(HeldRowPresentation.secondLine(paused, "A")).isEqualTo("A")
        // No current row (e.g. hidden by privacy projection): never "held".
        val hidden = PlaybackSession(currentUnavailable = SongAvailability.Reason.ROOT_UNAVAILABLE)
        assertThat(HeldRowPresentation.isHeld(hidden)).isFalse()
    }
}
