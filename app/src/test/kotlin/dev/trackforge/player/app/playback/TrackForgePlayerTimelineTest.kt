package dev.trackforge.player.app.playback

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * §9.1 [R9.1-01] / [R9.1-02] / [R9.1-04] on the Media3 adapter, seen through a real
 * [MediaController] connected to a [MediaSession] (what the notification, Android Auto and any
 * other controller see): the whole H+1+N+K window is published with per-row durations (a cue
 * child spans its cue region), and `seekTo(index, pos)` lands on the queue row behind that index
 * (BN-260, closes BN-204's exit).
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TrackForgePlayerTimelineTest {
    private fun song(id: Long, durationMs: Long = 60_000, cue: Pair<Long, Long>? = null) = Song(
        id = id, folderId = 1, normKey = "$id", fileName = "$id.flac", docUri = "content://$id",
        title = "Title $id", artist = "Artist", albumArtist = null, album = null, durationMs = durationMs,
        isCueChild = cue != null, cueStartMs = cue?.first, cueEndMs = cue?.second,
    )

    private fun entry(rowId: Long, song: Song, source: QueueItemSource = QueueItemSource.CONTEXT) =
        QueueEntry(QueueItem(rowId, song.id, rowId.toInt(), source), song)

    private lateinit var scope: CoroutineScope
    private lateinit var sessions: MutableStateFlow<PlaybackSession>
    private lateinit var controller: PlaybackController
    private lateinit var player: TrackForgePlayer
    private lateinit var mediaSession: MediaSession
    private lateinit var media: MediaController

    // history h1, current c, explicit x (Play Next), context k1 (a cue child), k2
    private val h1 = entry(1, song(11, durationMs = 30_000))
    private val c = entry(2, song(12, durationMs = 40_000))
    private val x = entry(3, song(13, durationMs = 50_000), QueueItemSource.PLAY_NEXT)
    private val k1 = entry(4, song(14, durationMs = 60_000, cue = 120_000L to 180_000L))
    private val k2 = entry(5, song(15, durationMs = 70_000))
    private val queue = listOf(h1, c, x, k1, k2)

    private fun session(current: QueueEntry, positionMs: Long = 5_000) = PlaybackSession(
        currentEntry = current,
        queue = queue,
        playbackState = PlaybackState(currentQueueItemId = current.queueItem.id),
        isPlaying = true,
        positionMs = positionMs,
        durationMs = current.song.durationMs,
        playWhenReady = true,
    )

    private fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        sessions = MutableStateFlow(session(c))
        val settings = mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        controller = mockk(relaxed = true) {
            every { session } returns sessions
            every { engineError } returns MutableStateFlow(null)
        }
        val library = mockk<LibraryRepository> {
            every { observeAllFolders() } returns flowOf(listOf(Folder(id = 1, rootId = 1, relPath = "Public")))
        }
        val privacy = mockk<PrivacyController> { every { state } returns MutableStateFlow(PrivacyState(revealed = true)) }
        player = TrackForgePlayer(controller, scope, settings, privacy, library, PlaybackPresentation(controller, library, privacy, scope))
        idle()
        val context = RuntimeEnvironment.getApplication()
        mediaSession = MediaSession.Builder(context, player).setId("timeline-test").build()
        val future = MediaController.Builder(context, mediaSession.token).buildAsync()
        idle()
        media = future.get(5, TimeUnit.SECONDS)
        idle()
    }

    @After fun tearDown() {
        media.release()
        mediaSession.release()
        player.release()
        idle()
        scope.cancel()
    }

    @Test fun controllerSeesTheWholeWindowWithPerRowDurations() {
        val timeline = media.currentTimeline
        assertThat(timeline.windowCount).isEqualTo(5)
        assertThat(media.currentMediaItemIndex).isEqualTo(1)
        val window = Timeline.Window()
        val ids = (0 until timeline.windowCount).map { timeline.getWindow(it, window).mediaItem.mediaId }
        assertThat(ids).containsExactly("11", "12", "13", "14", "15").inOrder()
        val durations = (0 until timeline.windowCount).map { timeline.getWindow(it, window).durationMs }
        // The cue child's window is its cue region (60 s), not the album image.
        assertThat(durations).containsExactly(30_000L, 40_000L, 50_000L, 60_000L, 70_000L).inOrder()
        assertThat(media.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM)).isTrue()
        assertThat(media.hasNextMediaItem()).isTrue()
    }

    @Test fun seekToIndexJumpsToThatQueueRowAtThePosition() {
        media.seekTo(4, 12_000L)
        idle()
        verify { controller.seekToQueueItem(5L, 12_000L) }
        sessions.value = session(k2, positionMs = 12_000)
        idle()
        assertThat(media.currentMediaItemIndex).isEqualTo(4)
        assertThat(media.currentMediaItem!!.mediaId).isEqualTo("15")
    }

    @Test fun seekToHistoryIndexWithoutPositionStartsTheRow() {
        media.seekToDefaultPosition(0)
        idle()
        verify { controller.seekToQueueItem(1L, 0L) }
    }

    @Test fun seekWithinTheCurrentIndexIsAPositionSeek() {
        media.seekTo(1, 20_000L)
        idle()
        verify { controller.seekTo(20_000L) }
        verify(exactly = 0) { controller.seekToQueueItem(any(), any()) }
    }

    @Test fun seekToNextGoesThroughTheControllerAndSettlesOnTheNewRow() {
        val transitions = mutableListOf<String?>()
        media.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                transitions += mediaItem?.mediaId
            }
        })
        media.seekToNext()
        idle()
        verify { controller.skipToNext() }
        sessions.value = session(x, positionMs = 0)
        idle()
        assertThat(media.currentMediaItemIndex).isEqualTo(2)
        // One transition: no bounce back to the old row while the skip is in flight (R9.1-08).
        assertThat(transitions).containsExactly("13")
    }

    @Test fun positionTicksKeepThePublishedPlaylist() {
        val before = player.currentTimeline
        sessions.value = session(c, positionMs = 6_000)
        idle()
        assertThat(player.currentTimeline).isEqualTo(before)
        assertThat(player.currentPosition).isEqualTo(6_000L)
    }

    @Test fun unknownDurationIsUnset() {
        val unknown = entry(9, song(19, durationMs = 0), QueueItemSource.APPEND)
        sessions.value = session(c).copy(queue = queue + unknown)
        idle()
        val window = player.currentTimeline.getWindow(5, Timeline.Window())
        assertThat(window.durationUs).isEqualTo(C.TIME_UNSET)
    }
}
