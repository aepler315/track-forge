package dev.trackforge.player.app.playback

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import com.google.common.truth.Truth.assertThat
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.playback.SessionTimeline
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * §9.2 [R9.2-05] playback resumption (BN-301): the `onPlaybackResumption` answer is the persisted
 * queue and position as a remote controller may see it, Media3 handing it back does not replace
 * the queue, and the manifest declares the one MEDIA_BUTTON receiver Media3 needs to offer
 * resumption at all.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PlaybackResumptionTest {
    private val publicFolder = Folder(id = 1, rootId = 1, relPath = "Public")
    private val hideRemoteFolder = Folder(id = 2, rootId = 1, relPath = "NoCar", flags = FolderFlag.HIDE_REMOTE.bit)
    private val privateFolder = Folder(id = 3, rootId = 1, relPath = "Diary", flags = FolderFlag.PRIVATE.bit)
    private val folders = listOf(publicFolder, hideRemoteFolder, privateFolder)

    private fun song(id: Long, folderId: Long = 1, durationMs: Long = 200_000, cue: Pair<Long, Long>? = null) = Song(
        id = id, folderId = folderId, normKey = "$id", fileName = "$id.flac", docUri = "content://$id",
        title = "Title $id", artist = "Artist $id", albumArtist = null, album = "Album", durationMs = durationMs,
        artSource = "content://art/$id", isCueChild = cue != null, cueStartMs = cue?.first, cueEndMs = cue?.second,
    )

    private fun entry(rowId: Long, song: Song, source: QueueItemSource = QueueItemSource.CONTEXT) =
        QueueEntry(QueueItem(rowId, song.id, rowId.toInt(), source), song)

    // history h, current c, Play Next x, a HIDE_REMOTE row r, a PRIVATE row p, context k (a cue child)
    private val h = entry(1, song(11))
    private val c = entry(2, song(12))
    private val x = entry(3, song(13), QueueItemSource.PLAY_NEXT)
    private val r = entry(4, song(14, folderId = 2))
    private val p = entry(5, song(15, folderId = 3))
    private val k = entry(6, song(16, durationMs = 600_000, cue = 60_000L to 150_000L))
    private val queue = listOf(h, c, x, r, p, k)
    private val state = PlaybackState(currentQueueItemId = 2, positionMs = 73_500)

    private fun build(
        queue: List<QueueEntry> = this.queue,
        state: PlaybackState = this.state,
        persistentQueue: Boolean = true,
        resumeOnLaunch: Boolean = true,
        lockScreenArt: Boolean = true,
    ) = PlaybackResumption.build(queue, state, folders, persistentQueue, resumeOnLaunch, lockScreenArt)

    @Test fun answerIsThePersistedQueueAtTheCurrentRowAndSavedPosition() {
        val answer = build()!!
        assertThat(answer.mediaItems.map { it.mediaId }).containsExactly("11", "12", "13", "16").inOrder()
        assertThat(answer.startIndex).isEqualTo(1)
        assertThat(answer.startPositionMs).isEqualTo(73_500L)
        val current = answer.mediaItems[1].mediaMetadata
        assertThat(current.title.toString()).isEqualTo("Title 12")
        assertThat(current.artist.toString()).isEqualTo("Artist 12")
        assertThat(current.albumTitle.toString()).isEqualTo("Album")
        assertThat(current.artworkUri.toString()).isEqualTo("content://art/12")
        assertThat(current.isPlayable).isTrue()
        // A cue child's duration is its cue region (R9-13), as the live session publishes it.
        assertThat(answer.mediaItems[3].mediaMetadata.durationMs).isEqualTo(90_000L)
        assertThat(PlaybackResumption.isResumption(answer.mediaItems)).isTrue()
    }

    @Test fun windowMatchesTheLiveSessionTimelineOverTheRemoteVisibleQueue() {
        val answer = build()!!
        val expected = SessionTimeline.compose(listOf(h, c, x, k), c.queueItem.id).map { it.mediaId }
        assertThat(answer.mediaItems.map { it.mediaId }).isEqualTo(expected)
    }

    @Test fun hideRemoteAndPrivateRowsAreNeverOffered() {
        val ids = build()!!.mediaItems.map { it.mediaId }
        assertThat(ids).containsNoneOf("14", "15")
    }

    @Test fun aHiddenCurrentRowIsOnlyThePlaceholder() {
        for (hidden in listOf(r, p)) {
            val answer = build(state = state.copy(currentQueueItemId = hidden.queueItem.id))!!
            assertThat(answer.mediaItems).hasSize(1)
            val item = answer.mediaItems.single()
            assertThat(item.mediaId).isEqualTo(PlaybackResumption.PRIVATE_MEDIA_ID)
            assertThat(item.mediaMetadata.title.toString()).isEqualTo("TrackForge")
            assertThat(item.mediaMetadata.artist).isNull()
            assertThat(item.mediaMetadata.artworkUri).isNull()
            assertThat(answer.startIndex).isEqualTo(0)
            assertThat(PlaybackResumption.isResumption(answer.mediaItems)).isTrue()
        }
    }

    @Test fun resumeOnLaunchOffReportsTheStartTheControllerWillMake() {
        // R9-12: with Resume on launch off the first start ignores the saved position.
        assertThat(build(resumeOnLaunch = false)!!.startPositionMs).isEqualTo(0L)
    }

    @Test fun lockScreenArtOffSendsNoArtwork() {
        assertThat(build(lockScreenArt = false)!!.mediaItems.map { it.mediaMetadata.artworkUri }.toSet())
            .containsExactly(null)
    }

    @Test fun nothingToResume() {
        assertThat(build(persistentQueue = false)).isNull()
        assertThat(build(state = PlaybackState())).isNull()
        assertThat(build(queue = emptyList())).isNull()
        assertThat(build(state = state.copy(currentQueueItemId = 99))).isNull()
    }

    @Test fun onlyBuiltItemsCountAsResumption() {
        assertThat(PlaybackResumption.isResumption(emptyList())).isFalse()
        assertThat(PlaybackResumption.isResumption(listOf(MediaItem.Builder().setMediaId("song:12").build()))).isFalse()
        val mixed = build()!!.mediaItems + MediaItem.Builder().setMediaId("13").build()
        assertThat(PlaybackResumption.isResumption(mixed)).isFalse()
    }

    /** Media3 offers resumption only with exactly one MEDIA_BUTTON receiver in the package. */
    @Test fun manifestDeclaresTheOneMedia3MediaButtonReceiver() {
        val context = RuntimeEnvironment.getApplication()
        val receivers = context.packageManager.queryBroadcastReceivers(
            Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(context.packageName),
            PackageManager.GET_RESOLVED_FILTER,
        )
        assertThat(receivers.map { it.activityInfo.name }).containsExactly("androidx.media3.session.MediaButtonReceiver")
        assertThat(receivers.single().activityInfo.exported).isTrue()
    }

    /**
     * End to end through Media3 1.5.1: a PLAY from a controller while the player has no current
     * item (process just started, queue not restored yet) asks `onPlaybackResumption`, applies the
     * answer with `setMediaItems` and plays. The answer must not replace the queue (no
     * `onPlayMediaIds` → `playSongIds`); the play goes to the controller, whose launch restore
     * prepares the persisted row.
     */
    @Test fun playWithNothingLoadedResumesWithoutReplacingTheQueue() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sessions = MutableStateFlow(PlaybackSession())
        val controller = mockk<PlaybackController>(relaxed = true) {
            every { session } returns sessions
            every { engineError } returns MutableStateFlow(null)
        }
        val settings = mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val library = mockk<LibraryRepository> { every { observeAllFolders() } returns flowOf(folders) }
        val privacy = mockk<PrivacyController> { every { state } returns MutableStateFlow(PrivacyState(revealed = false)) }
        val replaced = mutableListOf<List<String>>()
        val player = TrackForgePlayer(
            controller, scope, settings, privacy, library,
            PlaybackPresentation(controller, library, privacy, scope),
        ) { ids -> replaced += ids }
        var asked = 0
        val callback = object : MediaSession.Callback {
            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                asked++
                return Futures.immediateFuture(build()!!)
            }
        }
        val idle = { Shadows.shadowOf(Looper.getMainLooper()).idle() }
        idle()
        val context = RuntimeEnvironment.getApplication()
        val mediaSession = MediaSession.Builder(context, player).setId("resumption-test").setCallback(callback).build()
        val future = MediaController.Builder(context, mediaSession.token).buildAsync()
        idle()
        val media = future.get(5, TimeUnit.SECONDS)
        idle()
        try {
            assertThat(media.currentMediaItem).isNull()
            media.play()
            idle()
            assertThat(asked).isEqualTo(1)
            assertThat(replaced).isEmpty()
            verify(exactly = 0) { controller.playSongIds(any(), any(), any(), any(), any()) }
            verify { controller.play(any()) }
        } finally {
            media.release()
            mediaSession.release()
            player.release()
            idle()
            scope.cancel()
        }
    }
}
