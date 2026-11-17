package dev.trackforge.player.app.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * §9.1 [R9.1-02] on the Media3 adapter: the session item uid is the queue row, so the same song
 * queued twice in a row is still a media item transition (metadata/scrobble boundaries, §8.3b).
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SessionTimelineUidTest {
    private fun song(id: Long) = Song(
        id = id, folderId = 1, normKey = "$id", fileName = "$id.flac", docUri = "content://$id",
        title = "Title $id", artist = "Artist", albumArtist = null, album = null, durationMs = 60_000,
    )

    @Test fun duplicateSongOnTheNextQueueRowIsAMediaItemTransition() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val first = QueueEntry(QueueItem(10, 1, 0, QueueItemSource.CONTEXT), song(1))
        val second = QueueEntry(QueueItem(11, 1, 1, QueueItemSource.CONTEXT), song(1))
        val sessions = MutableStateFlow(PlaybackSession(currentEntry = first, queue = listOf(first, second), isPlaying = true))
        val settings = mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val controller = mockk<PlaybackController>(relaxed = true) {
            every { session } returns sessions
            every { engineError } returns MutableStateFlow(null)
        }
        val library = mockk<LibraryRepository> {
            every { observeAllFolders() } returns flowOf(listOf(Folder(id = 1, rootId = 1, relPath = "Public")))
        }
        val privacy = mockk<PrivacyController> { every { state } returns MutableStateFlow(PrivacyState(revealed = true)) }
        val player = TrackForgePlayer(controller, scope, settings, privacy, library, PlaybackPresentation(controller, library, privacy, scope))
        val transitions = mutableListOf<String?>()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                transitions += mediaItem?.mediaId
            }
        })
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            transitions.clear()
            val firstUid = player.currentTimeline.getPeriod(player.currentPeriodIndex, androidx.media3.common.Timeline.Period(), true).uid

            sessions.value = PlaybackSession(currentEntry = second, queue = listOf(first, second), isPlaying = true)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertThat(player.currentMediaItem!!.mediaId).isEqualTo("1")
            assertThat(transitions).containsExactly("1")
            val secondUid = player.currentTimeline.getPeriod(player.currentPeriodIndex, androidx.media3.common.Timeline.Period(), true).uid
            assertThat(secondUid).isNotEqualTo(firstUid)
        } finally {
            player.release()
            scope.cancel()
        }
    }
}
