package dev.trackforge.player.app.playback

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.HeldRowPresentation
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.SessionTimeline
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Media3 [Player] adapter over [PlaybackController] (§2 / M1). Media3 owns notification,
 * lock screen, AVRCP, and (later) Android Auto — never decode. Commands are forwarded to
 * the controller; state is rebuilt from [PlaybackController.session].
 */
@UnstableApi
class TrackForgePlayer(
    private val controller: PlaybackController,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val privacy: PrivacyController,
    private val library: LibraryRepository,
    private val presentation: PlaybackPresentation,
    private val onPlayMediaIds: (List<String>) -> Unit = {},
) : SimpleBasePlayer(Looper.getMainLooper()) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var latestSession: PlaybackSession = PlaybackSession()
    private var hasCurrent = false
    private var lockScreenArt: Boolean = true
    private var hasError = false

    init {
        scope.launch {
            controller.engineError.collectLatest { error ->
                hasError = error != null
                mainHandler.post { invalidateState() }
            }
        }
        scope.launch {
            presentation.remote.collectLatest { projected ->
                latestSession = projected.session
                hasCurrent = projected.hasCurrent
                mainHandler.post { invalidateState() }
            }
        }
        scope.launch {
            settings.observeValue(SettingsKeys.LOCK_SCREEN_ART).collectLatest { raw ->
                lockScreenArt = raw != "false"
                mainHandler.post { invalidateState() }
            }
        }
    }

    override fun getState(): State {
        val session = latestSession
        val current = session.currentSong
        val song = current
        // BN-124 exit / BN-215: a held restored row on an unreachable root is shown as unavailable
        // (second line, no seekable position), not as an ordinary paused track.
        val held = song != null && HeldRowPresentation.isHeld(session)
        val mediaItem = if (song != null) {
            MediaItem.Builder()
                .setMediaId(song.id.toString())
                .setUri(song.docUri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title ?: song.fileName)
                        .setArtist(HeldRowPresentation.secondLine(session, song.artist))
                        .setAlbumTitle(song.album)
                        .apply {
                            if (held) {
                                setSubtitle(HeldRowPresentation.LABEL)
                                setExtras(android.os.Bundle().apply { putBoolean(HeldRowPresentation.EXTRA_UNAVAILABLE, true) })
                            }
                        }
                        .apply {
                            if (lockScreenArt) {
                                ArtSource.coilModel(song.artSource)?.let { setArtworkUri(Uri.parse(it)) }
                            }
                        }
                        .build(),
                )
                .build()
        } else if (hasCurrent) {
            // Playing a private track while unrevealed: keep transport, scrub metadata (§16).
            MediaItem.Builder()
                .setMediaId("private")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("TrackForge")
                        .build(),
                )
                .build()
        } else {
            null
        }

        val playbackState = when {
            hasError || mediaItem == null -> Player.STATE_IDLE
            session.isPlaying -> Player.STATE_READY
            session.durationMs > 0L && session.positionMs >= session.durationMs -> Player.STATE_ENDED
            else -> Player.STATE_READY
        }

        val builder = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .add(Player.COMMAND_PLAY_PAUSE)
                    .add(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)
                    // Nothing is prepared for a held row: no seek bar (BN-215).
                    .apply { if (!held) add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) }
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                    .add(Player.COMMAND_GET_TIMELINE)
                    .add(Player.COMMAND_GET_METADATA)
                    .add(Player.COMMAND_SET_MEDIA_ITEM)
                    .add(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .add(Player.COMMAND_PREPARE)
                    .add(Player.COMMAND_SET_REPEAT_MODE)
                    .add(Player.COMMAND_SET_SHUFFLE_MODE)
                    // BN-105: the Bluetooth stack wants stop / rewind / fast-forward among the
                    // base actions (emulator log: "base actions not supported ... expected at
                    // least= 7f"). Seek back/forward land in handleSeek as positioned seeks.
                    .add(Player.COMMAND_STOP)
                    .add(Player.COMMAND_SEEK_BACK)
                    .add(Player.COMMAND_SEEK_FORWARD)
                    .build(),
            )
            .setPlayWhenReady(session.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setPlayerError(if (hasError) PlaybackException("Playback failed. Select a track to retry.", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED) else null)
            .setRepeatMode(
                when (session.playbackState.repeatMode) {
                    RepeatMode.OFF -> Player.REPEAT_MODE_OFF
                    RepeatMode.ONE -> Player.REPEAT_MODE_ONE
                    RepeatMode.QUEUE -> Player.REPEAT_MODE_ALL
                },
            )
            // R9.1-07: shuffleModeEnabled = shuffle ≠ off (Kotlin owns the play order).
            .setShuffleModeEnabled(session.playbackState.shuffleMode != ShuffleMode.OFF)

        if (mediaItem != null) {
            // R9.1-02: uid = the queue row, not the song, so the same song queued twice in a row
            // is still a media item transition. The full H+1+N+K playlist is BN-204.
            val uid: Any = session.currentEntry?.queueItem?.let(SessionTimeline::uid) ?: mediaItem.mediaId
            builder
                .setPlaylist(
                    listOf(
                        MediaItemData.Builder(uid)
                            .setMediaItem(mediaItem)
                            .setDurationUs(
                                if (session.durationMs > 0L && !held) {
                                    session.durationMs * 1_000L
                                } else {
                                    C.TIME_UNSET
                                },
                            )
                            .build(),
                    ),
                )
                .setContentPositionMs(session.positionMs)
        }

        return builder.build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) controller.play() else controller.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val ids = mediaItems.drop(startIndex.coerceAtLeast(0)).map { it.mediaId }
        if (ids.isNotEmpty()) onPlayMediaIds(ids)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> controller.skipToNext()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ->
                controller.skipToPrevious()
            else -> {
                if (positionMs != C.TIME_UNSET) {
                    controller.seekTo(positionMs.coerceAtLeast(0L))
                }
            }
        }
        return Futures.immediateVoidFuture()
    }

    /** R9.1-07 repeat OFF/ONE/ALL ↔ off/one/queue; written through the §19.3 Repeat setting. */
    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        controller.setRepeatMode(
            when (repeatMode) {
                Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                Player.REPEAT_MODE_ALL -> RepeatMode.QUEUE
                else -> RepeatMode.OFF
            },
        )
        return Futures.immediateVoidFuture()
    }

    /** R9.1-07: remote shuffle-on applies the §19.3 Shuffle mode default; off restores context order. */
    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        val on = latestSession.playbackState.shuffleMode != ShuffleMode.OFF
        if (on != shuffleModeEnabled) controller.toggleShuffle()
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        controller.stop()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        controller.stop()
        return Futures.immediateVoidFuture()
    }
}
