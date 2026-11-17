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
import com.google.common.util.concurrent.SettableFuture
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.playback.HeldRowPresentation
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.playback.SessionTimeline
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Media3 [Player] adapter over [PlaybackController] (§2 / M1). Media3 owns notification,
 * lock screen, AVRCP, and (later) Android Auto — never decode. Commands are forwarded to
 * the controller; state is rebuilt from [PlaybackController.session].
 *
 * §9.1 [R9.1-01]/[R9.1-02]: the published playlist is [SessionTimeline.compose] over the remote
 * (privacy-filtered) queue — H history rows, the current row, the explicit queue and K context
 * rows, one window per queue row with its own duration (a cue child is its own row, so its window
 * spans the cue region). [R9.1-04]: `seekTo(index, pos)` maps the index back to the queue row it
 * was published as and runs [PlaybackController.seekToQueueItem] (BN-260).
 *
 * Seeks made in-process (the Now Playing seek bar, jump-back, a restart) are published as a
 * [Player.DISCONTINUITY_REASON_SEEK] discontinuity whenever [PlaybackSession.seekCount] moves
 * (BN-300). Without it, Media3 only infers a discontinuity from a jump of 1 s or more against its
 * last state, so a drag (many small steps) never reached the session while paused.
 *
 * §9.2 [R9.2-05]: items built by [PlaybackResumption] keep the restored queue (BN-301).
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

    /** The playlist last returned by [getState]; seek indices refer to it (main thread only). */
    private var published: Published? = null
    private var publishedKey: TimelineKey? = null

    /** [PlaybackSession.seekCount] and current row of the last published state (BN-300). */
    private var publishedSeekCount: Long? = null
    private var publishedSeekRow: Long? = null

    /** Seeks whose futures complete once the session shows their result ([R9.1-08]). */
    private val pendingSeeks = ArrayList<PendingSeek>()

    init {
        scope.launch {
            controller.engineError.collectLatest { error ->
                hasError = error != null
                mainHandler.post { invalidateState() }
            }
        }
        scope.launch {
            presentation.remote.collectLatest { projected ->
                mainHandler.post {
                    latestSession = projected.session
                    hasCurrent = projected.hasCurrent
                    settlePendingSeeks(projected.session)
                    invalidateState()
                }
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
        // BN-124 exit / BN-215: a held restored row on an unreachable root is shown as unavailable
        // (second line, no seekable position), not as an ordinary paused track.
        val held = session.currentSong != null && HeldRowPresentation.isHeld(session)
        val timeline = timeline(session, held)
        published = timeline

        val playbackState = when {
            hasError || timeline == null -> Player.STATE_IDLE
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
                    // R9.1-04: controllers, Auto's queue and the notification jump by window index.
                    .add(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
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

        val currentRow = session.currentEntry?.queueItem?.id
        if (timeline != null) {
            builder
                .setPlaylist(timeline.items)
                .setCurrentMediaItemIndex(timeline.currentIndex)
                .setContentPositionMs(session.positionMs)
            // BN-300: one SEEK discontinuity per new seek on the same row, at the position the
            // seek landed on. A row change is an item transition and is left to Media3.
            val lastSeekCount = publishedSeekCount
            if (lastSeekCount != null && session.seekCount != lastSeekCount &&
                currentRow != null && currentRow == publishedSeekRow && !held
            ) {
                builder.setPositionDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, session.positionMs)
            }
        }
        publishedSeekCount = session.seekCount
        publishedSeekRow = currentRow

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
        // §9.2 [R9.2-05] / BN-301: Media3 applies an onPlaybackResumption result here, then plays.
        // Those items are the persisted queue, which the controller restores at launch by itself.
        // A play that arrives before the restore has landed sets playWhenReady, and the restore
        // then prepares and starts the row. Replacing the queue with these items would lose its
        // identity and the saved position, so they change nothing.
        if (PlaybackResumption.isResumption(mediaItems)) return Futures.immediateVoidFuture()
        val ids = mediaItems.drop(startIndex.coerceAtLeast(0)).map { it.mediaId }
        if (ids.isNotEmpty()) onPlayMediaIds(ids)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        val session = latestSession
        val startId = session.currentEntry?.queueItem?.id
        val startPos = session.positionMs
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                controller.skipToNext()
                return awaitSession { it.currentEntry?.queueItem?.id != startId }
            }
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                controller.skipToPrevious()
                // A previous either moves to the row before or restarts the current one.
                return awaitSession {
                    it.currentEntry?.queueItem?.id != startId || it.positionMs + RESTART_SLACK_MS < startPos
                }
            }
        }
        val timeline = published
        val target = timeline?.queueItemIds?.getOrNull(mediaItemIndex)
        if (timeline != null && mediaItemIndex != timeline.currentIndex && target != null && target != startId) {
            // R9.1-04: a window index is the queue row it was published as.
            controller.seekToQueueItem(target, if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L))
            return awaitSession { it.currentEntry?.queueItem?.id == target }
        }
        if (positionMs != C.TIME_UNSET) {
            controller.seekTo(positionMs.coerceAtLeast(0L))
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
        val pending = pendingSeeks.toList()
        pendingSeeks.clear()
        pending.forEach { it.future.set(null) }
        return Futures.immediateVoidFuture()
    }

    /**
     * The published playlist for [session], rebuilt only when the queue, the current row or what
     * the current window shows changes — not on every position tick.
     */
    private fun timeline(session: PlaybackSession, held: Boolean): Published? {
        val current = session.currentEntry
        if (current == null) {
            if (!hasCurrent) return null
            // Playing a private track while unrevealed: keep transport, scrub metadata (§16). No
            // other row is published: indices around a hidden row would locate it.
            publishedKey = null
            return Published(
                listOf(MediaItemData.Builder(PRIVATE_UID).setMediaItem(privateItem()).build()),
                listOf(null),
                0,
            )
        }
        val key = TimelineKey(
            queue = session.queue,
            currentQueueItemId = current.queueItem.id,
            lockScreenArt = lockScreenArt,
            held = held,
            currentDurationMs = session.durationMs,
            currentUnavailable = session.currentUnavailable,
        )
        val cached = published
        if (cached != null && key == publishedKey) return cached
        val composed = SessionTimeline.compose(session.queue, current.queueItem.id)
        val rows: List<QueueEntry> = if (composed.isEmpty()) {
            listOf(current)
        } else {
            val byId = HashMap<Long, QueueEntry>(session.queue.size * 2)
            for (entry in session.queue) byId[entry.queueItem.id] = entry
            composed.mapNotNull { byId[it.queueItemId] }
        }
        var currentIndex = 0
        val items = rows.mapIndexed { index, entry ->
            val isCurrent = entry.queueItem.id == current.queueItem.id
            if (isCurrent) currentIndex = index
            val durationMs = when {
                isCurrent && held -> 0L
                isCurrent && session.durationMs > 0L -> session.durationMs
                else -> playableDurationMs(entry.song)
            }
            MediaItemData.Builder(SessionTimeline.uid(entry.queueItem))
                .setMediaItem(mediaItem(entry.song, if (isCurrent) session else null, held && isCurrent))
                .setDurationUs(if (durationMs > 0L) durationMs * 1_000L else C.TIME_UNSET)
                .build()
        }
        publishedKey = key
        return Published(items, rows.map { it.queueItem.id }, currentIndex)
    }

    private fun mediaItem(song: Song, session: PlaybackSession?, held: Boolean): MediaItem =
        MediaItem.Builder()
            // R9.1-02: mediaId = songId (a cue child is its own song row).
            .setMediaId(song.id.toString())
            .setUri(song.docUri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title ?: song.fileName)
                    .setArtist(if (session != null) HeldRowPresentation.secondLine(session, song.artist) else song.artist)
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

    private fun privateItem(): MediaItem = MediaItem.Builder()
        .setMediaId(PRIVATE_UID)
        .setMediaMetadata(MediaMetadata.Builder().setTitle("TrackForge").build())
        .build()

    /** A future that completes when the session satisfies [done], or after [SEEK_SETTLE_TIMEOUT_MS]. */
    private fun awaitSession(done: (PlaybackSession) -> Boolean): ListenableFuture<*> {
        val pending = PendingSeek(SettableFuture.create(), done)
        pendingSeeks += pending
        mainHandler.postDelayed({
            if (pendingSeeks.remove(pending)) pending.future.set(null)
        }, SEEK_SETTLE_TIMEOUT_MS)
        return pending.future
    }

    private fun settlePendingSeeks(session: PlaybackSession) {
        if (pendingSeeks.isEmpty()) return
        val settled = pendingSeeks.filter { it.done(session) }
        if (settled.isEmpty()) return
        pendingSeeks.removeAll(settled.toSet())
        settled.forEach { it.future.set(null) }
    }

    private class PendingSeek(val future: SettableFuture<Any?>, val done: (PlaybackSession) -> Boolean)

    /** What the published playlist depends on; position ticks leave it equal. */
    private data class TimelineKey(
        val queue: List<QueueEntry>,
        val currentQueueItemId: Long,
        val lockScreenArt: Boolean,
        val held: Boolean,
        val currentDurationMs: Long,
        val currentUnavailable: Any?,
    )

    /** The published windows and the queue row behind each one (null = the private placeholder). */
    private class Published(val items: List<MediaItemData>, val queueItemIds: List<Long?>, val currentIndex: Int)

    companion object {
        private const val PRIVATE_UID = "private"

        /** Upper bound for a seek's future: a no-op skip (end of queue) must not hold state. */
        const val SEEK_SETTLE_TIMEOUT_MS = 500L

        /** A previous that lands this far before the start position counts as a restart. */
        private const val RESTART_SLACK_MS = 1_000L

        /** R9-13: playable duration — the cue region for cue children. */
        internal fun playableDurationMs(song: Song): Long {
            val start = song.cueStartMs
            val end = song.cueEndMs
            if (start != null && end != null && end > start) return end - start
            return song.durationMs
        }
    }
}
