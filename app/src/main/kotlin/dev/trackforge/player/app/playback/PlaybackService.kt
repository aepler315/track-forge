package dev.trackforge.player.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.app.MainActivity
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.QueueRepository
import dev.trackforge.player.core.data.auto.AutoBrowse
import dev.trackforge.player.core.data.auto.AutoNode
import dev.trackforge.player.core.data.auto.AutoSnapshot
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.search.SearchRepository
import dev.trackforge.player.core.settings.AndroidAutoTabs
import dev.trackforge.player.core.settings.HeadsetAction
import dev.trackforge.player.core.settings.HeadsetClickDecoder
import dev.trackforge.player.core.settings.HeadsetGesture
import dev.trackforge.player.core.settings.NotificationSlot
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Media3 library session (Â§2 / Â§17 / Â§18.7): notification, lock screen, AVRCP, Android Auto browse.
 * Does not decode audio â€” [TrackForgePlayer] forwards to [PlaybackController].
 */
@AndroidEntryPoint
@UnstableApi
class PlaybackService : MediaLibraryService() {

    @Inject lateinit var playbackController: PlaybackController

    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var libraryRepository: LibraryRepository

    @Inject lateinit var playlistRepository: PlaylistRepository

    @Inject lateinit var queueRepository: QueueRepository

    @Inject lateinit var searchRepository: SearchRepository

    @Inject lateinit var privacyController: PrivacyController
    @Inject lateinit var playbackPresentation: PlaybackPresentation

    private var mediaSession: MediaLibrarySession? = null
    private var layoutJob: Job? = null
    private val headset = HeadsetClickDecoder()
    private val headsetHandler = Handler(Looper.getMainLooper())
    /** One-shot decoder deadline callback; never polls while idle (§21.2). */
    private val headsetTicker = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            headset.onLongTick(now)?.let { fireHeadset(it) }
            headset.onWindowTick(now)?.let { fireHeadset(it) }
            scheduleHeadsetDeadline()
        }
    }

    private fun scheduleHeadsetDeadline() {
        headsetHandler.removeCallbacks(headsetTicker)
        val deadline = headset.nextDeadline() ?: return
        val delayMs = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        headsetHandler.postDelayed(headsetTicker, delayMs)
    }

    override fun onCreate() {
        super.onCreate()
        val player = TrackForgePlayer(
            playbackController,
            applicationScope,
            settings,
            privacyController,
            libraryRepository,
            playbackPresentation,
        ) { ids ->
            applicationScope.launch { playAutoMedia(ids) }
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(sessionActivity)
            .build()
            // Playback starts in-process (PlaybackController), so no MediaController binds before
            // PlaybackServiceConnector's startForegroundService. Media3 only manages the
            // notification and startForeground for sessions it knows about, and adds a session
            // on its own only when a controller connects. Without this (and the notification
            // controller accepted in onConnect) the service never went foreground and the app
            // died with ForegroundServiceDidNotStartInTimeException ~30 s after the first play
            // (D1 emulator run, BN-104; PlaybackServiceForegroundTest).
            .also { addSession(it) }
        layoutJob = applicationScope.launch {
            combine(
                settings.observeValue(SettingsKeys.NOTIFICATION_SLOT_1),
                settings.observeValue(SettingsKeys.NOTIFICATION_SLOT_2),
                playbackPresentation.remote.map { it.session.currentSong?.favorite }.distinctUntilChanged(),
            ) { slot1, slot2, favorite ->
                Triple(slot1, slot2, favorite == true)
            }.collect { (slot1, slot2, favorite) ->
                mediaSession?.setCustomLayout(
                    customButtons(
                        NotificationSlot.parse(slot1, NotificationSlot.JUMP_BACK),
                        NotificationSlot.parse(slot2, NotificationSlot.FAVORITE),
                        favorite,
                    ),
                )
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onDestroy() {
        headsetHandler.removeCallbacks(headsetTicker)
        layoutJob?.cancel()
        layoutJob = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private suspend fun autoEnabled(): Boolean =
        settings.observeValue(SettingsKeys.ANDROID_AUTO).first().ifBlank { "true" } != "false"

    private suspend fun tabs(): List<String> =
        AndroidAutoTabs.parse(settings.observeValue(SettingsKeys.ANDROID_AUTO_TABS).first())

    private suspend fun snapshot(playlistId: Long? = null): AutoSnapshot {
        val songs = libraryRepository.observeAllSongs().first()
        val folders = libraryRepository.observeAllFolders().first()
        val playlists = playlistRepository.observePlaylists().first()
        val roots = libraryRepository.observeRoots().first()
        val playlistSongs = if (playlistId != null) {
            mapOf(playlistId to playlistRepository.observeItems(playlistId).first().mapNotNull { it.song })
        } else {
            emptyMap()
        }
        return AutoSnapshot(songs, folders, playlists, roots, playlistSongs)
    }

    private suspend fun playAutoMedia(mediaIds: List<String>) {
        val playlistId = mediaIds.firstNotNullOfOrNull { id ->
            id.takeIf { it.startsWith(AutoBrowse.PLAYLIST_PREFIX) }
                ?.removePrefix(AutoBrowse.PLAYLIST_PREFIX)?.toLongOrNull()
        }
        val snap = withContext(Dispatchers.IO) { snapshot(playlistId) }
        val songIds = mediaIds.flatMap { AutoBrowse.playIds(it, snap) }.distinct()
        if (songIds.isNotEmpty()) playbackController.playSongIds(songIds)
    }

    internal inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = future {
            if (!autoEnabled()) return@future emptyList()
            mediaItems.flatMap { request ->
                val query = request.requestMetadata.searchQuery
                val ids = if (query != null) {
                    searchVisible(query).map { it.id }
                } else {
                    val playlistId = request.mediaId.removePrefix(AutoBrowse.PLAYLIST_PREFIX)
                        .toLongOrNull().takeIf { request.mediaId.startsWith(AutoBrowse.PLAYLIST_PREFIX) }
                    AutoBrowse.playIds(request.mediaId, snapshot(playlistId))
                }
                // The native player resolves these identities again before playing. Never
                // accept a controller-supplied URI or disclose private storage locations.
                ids.map { id -> MediaItem.Builder().setMediaId(AutoBrowse.SONG_PREFIX + id).build() }
            }
        }

        /**
         * §9.2 [R9.2-05] (BN-301): the persisted queue and position for the SystemUI resumption
         * card and a Bluetooth PLAY after process death (Media3 asks only when the player has no
         * current item). Read from storage, not from the session flow, which is still empty on a
         * cold start. Read-only: SystemUI asks at boot just to draw its card, so nothing starts
         * here; playback starts only when the user presses play (autoplay stays off, §17).
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            applicationScope.launch(Dispatchers.IO) {
                try {
                    val answer = PlaybackResumption.build(
                        queue = queueRepository.observeQueueWithSongs().first(),
                        state = queueRepository.observePlaybackState().first(),
                        folders = libraryRepository.observeAllFolders().first(),
                        persistentQueue = settings.observeValue(SettingsKeys.PERSISTENT_QUEUE).first() != "false",
                        resumeOnLaunch = settings.observeValue(SettingsKeys.RESUME_ON_LAUNCH).first() != "false",
                        lockScreenArt = settings.observeValue(SettingsKeys.LOCK_SCREEN_ART).first() != "false",
                    )
                    // Media3's own "nothing to resume" answer is an UnsupportedOperationException.
                    if (answer == null) result.setException(UnsupportedOperationException("Nothing to resume"))
                    else result.set(answer)
                } catch (t: Throwable) {
                    result.setException(t)
                }
            }
            return result
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // Media3 trusts our own UID, system controllers and callers holding
            // media-control permission. Do not grant transport/library commands
            // to arbitrary applications just because the service is discoverable.
            // Media3's own notification controller is not "trusted" by that test on API 35
            // (D1 emulator run: "Session rejected the connection request"); rejecting it left
            // the service without a notification or startForeground (BN-104).
            if (!controller.isTrusted && !session.isMediaNotificationController(controller)) {
                return MediaSession.ConnectionResult.reject()
            }
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(NotificationSlot.JUMP_BACK, Bundle.EMPTY))
                .add(SessionCommand(NotificationSlot.FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(NotificationSlot.VARIANT_CYCLE, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                ?: return false
            if (event.keyCode != KeyEvent.KEYCODE_HEADSETHOOK) return false
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) return true
            val now = SystemClock.elapsedRealtime()
            headset.onKey(event.action == KeyEvent.ACTION_DOWN, now)?.let { fireHeadset(it) }
            scheduleHeadsetDeadline()
            return true
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                NotificationSlot.JUMP_BACK -> playbackController.jumpBack()
                NotificationSlot.FAVORITE -> {
                    val song = playbackController.session.value.currentSong
                    if (song != null) playbackController.toggleFavorite(song.id, song.favorite)
                }
                NotificationSlot.VARIANT_CYCLE -> playbackController.cycleVariant()
                else -> return Futures.immediateFuture(
                    SessionResult(SessionError.ERROR_NOT_SUPPORTED),
                )
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            if (!autoEnabled()) {
                return@future LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED, params)
            }
            LibraryResult.ofItem(rootItem(), params)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            if (!autoEnabled()) {
                return@future LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED, params)
            }
            val playlistId = parentId.takeIf { it.startsWith(AutoBrowse.PLAYLIST_PREFIX) }
                ?.removePrefix(AutoBrowse.PLAYLIST_PREFIX)?.toLongOrNull()
            val nodes = AutoBrowse.page(
                AutoBrowse.children(parentId, snapshot(playlistId), tabs()),
                page,
                pageSize,
            )
            LibraryResult.ofItemList(ImmutableList.copyOf(nodes.map { it.toMediaItem() }), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            if (!autoEnabled()) {
                return@future LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED)
            }
            val playlistId = mediaId.takeIf { it.startsWith(AutoBrowse.PLAYLIST_PREFIX) }
                ?.removePrefix(AutoBrowse.PLAYLIST_PREFIX)?.toLongOrNull()
            val node = AutoBrowse.item(mediaId, snapshot(playlistId), tabs())
                ?: return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            LibraryResult.ofItem(node.toMediaItem(), null)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = future {
            if (!autoEnabled()) {
                return@future LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED, params)
            }
            val count = searchVisible(query).size
            session.notifySearchResultChanged(browser, query, count, params)
            LibraryResult.ofVoid(params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            if (!autoEnabled()) {
                return@future LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED, params)
            }
            val hits = searchVisible(query)
            val window = AutoBrowse.page(
                hits.map { song ->
                    AutoNode(
                        mediaId = AutoBrowse.SONG_PREFIX + song.id,
                        title = song.title ?: song.fileName,
                        subtitle = song.artist,
                        browsable = false,
                        playable = true,
                    )
                },
                page,
                pageSize,
            )
            LibraryResult.ofItemList(ImmutableList.copyOf(window.map { it.toMediaItem() }), params)
        }

        private suspend fun searchVisible(query: String) = AutoBrowse.visibleSongs(
            searchRepository.searchSongs(query),
            libraryRepository.observeAllFolders().first(),
        )
    }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        applicationScope.launch(Dispatchers.IO) {
            try {
                result.set(block())
            } catch (t: Throwable) {
                result.setException(t)
            }
        }
        return result
    }

    private fun fireHeadset(gesture: HeadsetGesture) {
        applicationScope.launch {
            val single = settings.observeValue(SettingsKeys.BUTTON_SINGLE).first()
            val double = settings.observeValue(SettingsKeys.BUTTON_DOUBLE).first()
            val triple = settings.observeValue(SettingsKeys.BUTTON_TRIPLE).first()
            val longPress = settings.observeValue(SettingsKeys.BUTTON_LONG).first()
            when (headset.actionFor(gesture, single, double, triple, longPress)) {
                HeadsetAction.PLAY_PAUSE -> playbackController.togglePlayPause()
                HeadsetAction.NEXT -> playbackController.skipToNext()
                HeadsetAction.PREVIOUS -> playbackController.skipToPrevious()
                HeadsetAction.JUMP_BACK -> playbackController.jumpBack()
                HeadsetAction.VARIANT_CYCLE -> playbackController.cycleVariant()
                HeadsetAction.FAVORITE -> {
                    val song = playbackController.session.value.currentSong
                    if (song != null) playbackController.toggleFavorite(song.id, song.favorite)
                }
                HeadsetAction.NONE -> Unit
            }
        }
    }

    companion object {
        fun customButtons(slot1: String, slot2: String, favorite: Boolean): List<CommandButton> =
            listOfNotNull(
                buttonFor(slot1, favorite, CommandButton.SLOT_BACK_SECONDARY),
                buttonFor(slot2, favorite, CommandButton.SLOT_FORWARD_SECONDARY),
            )

        private fun buttonFor(slot: String, favorite: Boolean, extraSlot: Int): CommandButton? {
            val (icon, name) = when (slot) {
                NotificationSlot.JUMP_BACK -> CommandButton.ICON_SKIP_BACK_5 to "Jump-back"
                NotificationSlot.FAVORITE ->
                    (if (favorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED) to "Favorite"
                NotificationSlot.VARIANT_CYCLE -> CommandButton.ICON_SYNC to "Variant cycle"
                else -> return null
            }
            return CommandButton.Builder(icon)
                .setDisplayName(name)
                .setSessionCommand(SessionCommand(slot, Bundle.EMPTY))
                .setSlots(extraSlot)
                .build()
        }

        private fun rootItem(): MediaItem = AutoNode(
            mediaId = AutoBrowse.ROOT,
            title = "TrackForge",
            browsable = true,
            playable = false,
        ).toMediaItem()

        private fun AutoNode.toMediaItem(): MediaItem {
            val meta = MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(subtitle)
                .setIsBrowsable(browsable)
                .setIsPlayable(playable)
                .build()
            return MediaItem.Builder()
                .setMediaId(mediaId)
                .setMediaMetadata(meta)
                .build()
        }
    }
}
