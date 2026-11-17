package dev.trackforge.player.app.playback

import android.os.Looper
import androidx.media3.common.Player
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
 * BN-300: an in-process seek (the Now Playing seek bar, jump-back, a restart) reaches every
 * session controller at once, paused or playing, as a SEEK discontinuity at the position the seek
 * landed on. Seen through a real [MediaController] on a [MediaSession] over [TrackForgePlayer].
 *
 * The app's seek bar calls `PlaybackController.seekTo` directly, so these tests drive the session
 * flow the way the controller does ([PlaybackSession.seekCount] bumps with the new position). A
 * `MediaController.seekTo` would not test the bug: Media3 builds its own discontinuity for
 * controller-sent seeks. The Robolectric clock is never advanced, so no periodic position update
 * can hide a missing event.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SessionSeekPositionTest {
    private fun song(id: Long) = Song(
        id = id, folderId = 1, normKey = "$id", fileName = "$id.flac", docUri = "content://$id",
        title = "Title $id", artist = "Artist", albumArtist = null, album = null, durationMs = 240_000,
    )

    private fun entry(rowId: Long, song: Song) = QueueEntry(QueueItem(rowId, song.id, rowId.toInt(), QueueItemSource.CONTEXT), song)

    private val a = entry(1, song(11))
    private val b = entry(2, song(12))
    private val queue = listOf(a, b)

    private fun session(current: QueueEntry, positionMs: Long, playing: Boolean, seekCount: Long = 0) = PlaybackSession(
        currentEntry = current,
        queue = queue,
        playbackState = PlaybackState(currentQueueItemId = current.queueItem.id),
        isPlaying = playing,
        positionMs = positionMs,
        durationMs = current.song.durationMs,
        playWhenReady = playing,
        seekCount = seekCount,
    )

    private lateinit var scope: CoroutineScope
    private lateinit var sessions: MutableStateFlow<PlaybackSession>
    private lateinit var player: TrackForgePlayer
    private lateinit var mediaSession: MediaSession
    private lateinit var media: MediaController
    private val discontinuities = mutableListOf<Int>()

    private fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        sessions = MutableStateFlow(session(a, positionMs = 5_000, playing = false))
        val settings = mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val controller = mockk<PlaybackController>(relaxed = true) {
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
        mediaSession = MediaSession.Builder(context, player).setId("seek-test").build()
        val future = MediaController.Builder(context, mediaSession.token).buildAsync()
        idle()
        media = future.get(5, TimeUnit.SECONDS)
        idle()
        media.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                discontinuities += reason
            }
        })
        assertThat(media.currentPosition).isEqualTo(5_000L)
    }

    @After fun tearDown() {
        media.release()
        mediaSession.release()
        player.release()
        idle()
        scope.cancel()
    }

    /** The reported bug: a paused drag is many sub-second steps; each must reach the controller. */
    @Test fun pausedDragStepsReachTheControllerAtOnce() {
        var count = 0L
        for (position in 5_200L..6_400L step 200L) {
            sessions.value = session(a, position, playing = false, seekCount = ++count)
            idle()
            assertThat(media.currentPosition).isEqualTo(position)
        }
        assertThat(discontinuities).hasSize(count.toInt())
        assertThat(discontinuities.toSet()).containsExactly(Player.DISCONTINUITY_REASON_SEEK)
    }

    /**
     * Why the counter is needed (Media3 1.5.1 `SimpleBasePlayer`): a position change under 1 s
     * with no declared discontinuity notifies nobody, so a paused controller keeps the old value.
     * This was the whole path before BN-300. If a Media3 re-pin changes this, revisit BN-300.
     */
    @Test fun withoutASeekCountASubSecondPausedMoveIsSilent() {
        sessions.value = session(a, 5_300L, playing = false)
        idle()
        assertThat(media.currentPosition).isEqualTo(5_000L)
        assertThat(discontinuities).isEmpty()
    }

    @Test fun aSmallSeekWhilePlayingReachesTheControllerAtOnce() {
        sessions.value = session(a, 5_000L, playing = true)
        idle()
        sessions.value = session(a, 5_400L, playing = true, seekCount = 1)
        idle()
        assertThat(discontinuities).containsExactly(Player.DISCONTINUITY_REASON_SEEK)
        // Playing: the controller extrapolates from the new anchor (the clock does not move here).
        assertThat(media.currentPosition).isWithin(100L).of(5_400L)
    }

    @Test fun positionTicksAndRepublishingDoNotRepeatTheSeek() {
        sessions.value = session(a, 5_600L, playing = false, seekCount = 1)
        idle()
        // The same count again (another emission, e.g. a settings change) is not a new seek.
        sessions.value = session(a, 5_600L, playing = false, seekCount = 1).copy(durationMs = 239_000)
        idle()
        sessions.value = session(a, 5_700L, playing = true, seekCount = 1)
        idle()
        assertThat(discontinuities).containsExactly(Player.DISCONTINUITY_REASON_SEEK)
    }

    @Test fun aSeekThatChangesRowIsAnItemTransitionNotAPositionSeek() {
        sessions.value = session(b, 0L, playing = false, seekCount = 1)
        idle()
        assertThat(media.currentMediaItem!!.mediaId).isEqualTo("12")
        assertThat(discontinuities).doesNotContain(Player.DISCONTINUITY_REASON_SEEK)
    }
}
