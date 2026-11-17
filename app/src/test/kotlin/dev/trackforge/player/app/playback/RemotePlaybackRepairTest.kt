package dev.trackforge.player.app.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.*
import dev.trackforge.player.core.data.playback.*
import dev.trackforge.player.core.data.privacy.*
import dev.trackforge.player.core.data.search.SearchRepository
import dev.trackforge.player.core.model.*
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application=android.app.Application::class)
class RemotePlaybackRepairTest {
    private fun song(id: Long, folder: Long)=Song(id=id,folderId=folder,normKey="$id",fileName="$id.wav",docUri="content://$id",title="Title $id",artist="Artist",albumArtist=null,album=null,durationMs=1000)

    @Test fun rejectsUntrustedControllersBeforeGrantingCommands() {
        val service = PlaybackService()
        val controller = mockk<MediaSession.ControllerInfo> {
            every { isTrusted } returns false
        }
        val session = mockk<MediaSession> { every { isMediaNotificationController(controller) } returns false }
        val result = service.LibraryCallback().onConnect(session, controller)
        assertThat(result.isAccepted).isFalse()
    }

    /** BN-104: Media3's own notification controller must connect, or the service never goes foreground. */
    @Test fun acceptsMedia3NotificationControllerEvenWhenNotTrusted() {
        val service = PlaybackService()
        val controller = mockk<MediaSession.ControllerInfo> { every { isTrusted } returns false }
        val session = mockk<MediaSession>(relaxed = true) { every { isMediaNotificationController(controller) } returns true }
        assertThat(service.LibraryCallback().onConnect(session, controller).isAccepted).isTrue()
    }

    /** BN-105: the Bluetooth stack (AVRCP/MCP) wants stop, rewind and fast-forward among the base actions. */
    @Test fun remotePlayerAdvertisesBluetoothBaseTransportCommands() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val current=QueueEntry(QueueItem(10,1,0,QueueItemSource.APPEND),song(1,1))
        val sessions=MutableStateFlow(PlaybackSession(currentEntry=current,queue=listOf(current),isPlaying=true))
        val settings=mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val controller=mockk<PlaybackController>(relaxed=true) { every { session } returns sessions;every { engineError } returns MutableStateFlow(null) }
        val library=mockk<LibraryRepository> { every { observeAllFolders() } returns flowOf(listOf(Folder(id=1,rootId=1,relPath="Public"))) }
        val privacy=mockk<PrivacyController> { every { state } returns MutableStateFlow(PrivacyState(revealed=true)) }
        val player=TrackForgePlayer(controller,scope,settings,privacy,library,PlaybackPresentation(controller,library,privacy,scope))
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            listOf(Player.COMMAND_STOP, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD).forEach {
                assertThat(player.isCommandAvailable(it)).isTrue()
            }
            player.stop()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            verify { controller.stop() }
        } finally { player.release();scope.cancel() }
    }

    /** BN-105: rewind / fast-forward from a headset land as positioned seeks of the default increments. */
    @Test fun remoteSeekBackAndForwardSeekByTheDefaultIncrements() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val current=QueueEntry(QueueItem(10,1,0,QueueItemSource.APPEND),song(1,1).copy(durationMs=60_000))
        val sessions=MutableStateFlow(PlaybackSession(currentEntry=current,queue=listOf(current),isPlaying=false,positionMs=20_000))
        val settings=mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val controller=mockk<PlaybackController>(relaxed=true) { every { session } returns sessions;every { engineError } returns MutableStateFlow(null) }
        val library=mockk<LibraryRepository> { every { observeAllFolders() } returns flowOf(listOf(Folder(id=1,rootId=1,relPath="Public"))) }
        val privacy=mockk<PrivacyController> { every { state } returns MutableStateFlow(PrivacyState(revealed=true)) }
        val player=TrackForgePlayer(controller,scope,settings,privacy,library,PlaybackPresentation(controller,library,privacy,scope))
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            player.seekBack()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            verify { controller.seekTo(20_000L - player.seekBackIncrement) }
            player.seekForward()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            verify { controller.seekTo(20_000L + player.seekForwardIncrement) }
            verify(exactly=0) { controller.skipToNext() }
            verify(exactly=0) { controller.skipToPrevious() }
        } finally { player.release();scope.cancel() }
    }

    /** BN-124 exit / BN-215: a held restored row on an unreachable root reads as unavailable remotely. */
    @Test fun heldUnavailableRowIsNotAnOrdinaryPausedItem() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val current=QueueEntry(QueueItem(10,1,0,QueueItemSource.APPEND),song(1,1).copy(durationMs=60_000))
        val sessions=MutableStateFlow(PlaybackSession(currentEntry=current,queue=listOf(current),isPlaying=false,positionMs=6_000,
            currentUnavailable=SongAvailability.Reason.ROOT_UNAVAILABLE))
        val settings=mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val controller=mockk<PlaybackController>(relaxed=true) { every { session } returns sessions;every { engineError } returns MutableStateFlow(null) }
        val library=mockk<LibraryRepository> { every { observeAllFolders() } returns flowOf(listOf(Folder(id=1,rootId=1,relPath="Public"))) }
        val privacy=mockk<PrivacyController> { every { state } returns MutableStateFlow(PrivacyState(revealed=true)) }
        val player=TrackForgePlayer(controller,scope,settings,privacy,library,PlaybackPresentation(controller,library,privacy,scope))
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val meta=player.mediaMetadata
            assertThat(meta.title.toString()).isEqualTo("Title 1")
            assertThat(meta.artist.toString()).isEqualTo(HeldRowPresentation.LABEL)
            assertThat(meta.subtitle.toString()).isEqualTo(HeldRowPresentation.LABEL)
            assertThat(meta.extras?.getBoolean(HeldRowPresentation.EXTRA_UNAVAILABLE)).isTrue()
            assertThat(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)).isFalse()
            assertThat(player.duration).isEqualTo(androidx.media3.common.C.TIME_UNSET)
            // Play stays available: it runs the normal skip-with-toast path.
            assertThat(player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)).isTrue()

            // The root comes back: an ordinary paused item again.
            sessions.value=sessions.value.copy(currentUnavailable=null)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertThat(player.mediaMetadata.artist.toString()).isEqualTo("Artist")
            assertThat(player.mediaMetadata.subtitle).isNull()
            assertThat(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)).isTrue()
        } finally { player.release();scope.cancel() }
    }

    @Test fun voiceAndBrowseResolveOnlyPublicPlayableIdentities() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val folders=MutableStateFlow(listOf(Folder(id=1,rootId=1,relPath="Public"),Folder(id=2,rootId=1,relPath="Private",flags=FolderFlag.PRIVATE.bit)))
        val songs=listOf(song(1,1),song(2,2),song(3,99))
        val settings=mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val library=mockk<LibraryRepository> {
            every { observeAllFolders() } returns folders
            every { observeAllSongs() } returns flowOf(songs)
            every { observeRoots() } returns flowOf(emptyList())
        }
        val playlists=mockk<PlaylistRepository> { every { observePlaylists() } returns flowOf(emptyList()) }
        val search=mockk<SearchRepository> { coEvery { searchSongs(any()) } returns songs }
        val service=PlaybackService().apply {
            applicationScope=scope;this.settings=settings;libraryRepository=library;playlistRepository=playlists;searchRepository=search
        }
        try {
            val callback=service.LibraryCallback()
            val voice=MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("Title").build()).build()
            val resolved=callback.onAddMediaItems(mockk(),mockk(),listOf(voice)).get(5,TimeUnit.SECONDS)
            assertThat(resolved.map { it.mediaId }).containsExactly("song:1")
            assertThat(resolved.single().localConfiguration).isNull()
            val browse=MediaItem.Builder().setMediaId("song:1").setUri("content://attacker-supplied").build()
            assertThat(callback.onAddMediaItems(mockk(),mockk(),listOf(browse)).get(5,TimeUnit.SECONDS).single().localConfiguration).isNull()
            folders.value=emptyList()
            assertThat(callback.onAddMediaItems(mockk(),mockk(),listOf(voice,browse)).get(5,TimeUnit.SECONDS)).isEmpty()
        } finally { scope.cancel() }
    }

    @Test fun media3AlwaysScrubsPrivateIdsUrisMetadataAndErrorDetails() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val secret=song(2,2)
        val current=QueueEntry(QueueItem(10,2,0,QueueItemSource.APPEND),secret)
        val sessions=MutableStateFlow(PlaybackSession(currentEntry=current,queue=listOf(current),isPlaying=true))
        val errors=MutableStateFlow<EnginePlaybackError?>(null)
        val visibility=MutableStateFlow(PrivacyState(revealed=true))
        val settings=mockk<SettingsRepository> { every { observeValue(any()) } returns flowOf("true") }
        val controller=mockk<PlaybackController>(relaxed=true) { every { session } returns sessions;every { engineError } returns errors }
        val library=mockk<LibraryRepository> { every { observeAllFolders() } returns flowOf(listOf(Folder(id=1,rootId=1,relPath="Public"),Folder(id=2,rootId=1,relPath="Private",flags=FolderFlag.PRIVATE.bit))) }
        val privacy=mockk<PrivacyController> { every { state } returns visibility }
        val player=TrackForgePlayer(controller,scope,settings,privacy,library,PlaybackPresentation(controller,library,privacy,scope))
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertThat(player.currentMediaItem!!.mediaId).isEqualTo("private")
            assertThat(player.currentMediaItem!!.localConfiguration).isNull()
            assertThat(player.mediaMetadata.title.toString()).isEqualTo("TrackForge")
            assertThat(player.mediaMetadata.artist).isNull()
            visibility.value=PrivacyState();Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertThat(player.currentMediaItem!!.mediaId).isEqualTo("private")
            errors.value=EnginePlaybackError(secret.docUri,EngineFailureStage.PREPARE,"Private decoder path")
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertThat(player.playerError!!.message).isEqualTo("Playback failed. Select a track to retry.")
            val public=current.copy(song=song(1,1))
            sessions.value=sessions.value.copy(currentEntry=public,queue=listOf(public));errors.value=null
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertThat(player.mediaMetadata.title.toString()).isEqualTo("Title 1")
            assertThat(player.playerError).isNull()
        } finally { player.release();scope.cancel() }
    }
}
