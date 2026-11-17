package dev.trackforge.player.app.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.auto.AutoBrowse
import dev.trackforge.player.core.data.playback.SessionTimeline
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.Song

/**
 * §9.2 [R9.2-05] Media3 playback resumption (BN-301): what `onPlaybackResumption` answers for
 * system media controls (the SystemUI resumption card) and a Bluetooth PLAY when the process is
 * dead. It is the persisted queue and position, as the session would publish them.
 *
 * - The caller is a REMOTE controller (§7 [R7-09], §16 [R16-11]): rows in HIDE_REMOTE or PRIVATE
 *   folders are dropped, exactly as [dev.trackforge.player.core.data.playback.PlaybackPresentation]
 *   projects the live session. A hidden current row is published as the "TrackForge" placeholder
 *   alone, with no neighbours (indices around a hidden row would locate it), as [TrackForgePlayer]
 *   does.
 * - The window is [SessionTimeline.compose] (H history rows, the current row, the explicit queue,
 *   K context rows), starting at the current row.
 * - The position is the saved display position. With §19 Resume on launch off, [R9-12] makes the
 *   first start ignore it, so 0 is reported, which is what the controller will do (BN-302).
 * - Building the answer has no side effects: SystemUI asks at boot only to draw its card.
 *
 * Every item carries [EXTRA_RESUMPTION] so [TrackForgePlayer.handleSetMediaItems] can keep the
 * controller's own restored queue when Media3 hands the answer back (only in-process code can set
 * it: controller-sent items are rebuilt by `onAddMediaItems`).
 */
@UnstableApi
object PlaybackResumption {
    /** Request-metadata extra marking an item built here. */
    const val EXTRA_RESUMPTION = "dev.trackforge.player.RESUMPTION"

    /** Media id of the placeholder for a hidden current row (as [TrackForgePlayer] publishes it). */
    const val PRIVATE_MEDIA_ID = "private"

    /**
     * The resumption answer, or null when there is nothing to resume: the persistent queue is off
     * (the launch policy clears it), or there is no current row.
     */
    fun build(
        queue: List<QueueEntry>,
        state: PlaybackState,
        folders: List<Folder>,
        persistentQueue: Boolean,
        resumeOnLaunch: Boolean,
        lockScreenArt: Boolean,
    ): MediaSession.MediaItemsWithStartPosition? {
        if (!persistentQueue) return null
        val currentId = state.currentQueueItemId ?: return null
        val current = queue.firstOrNull { it.queueItem.id == currentId } ?: return null
        val startPositionMs = if (resumeOnLaunch) state.positionMs.coerceAtLeast(0L) else 0L
        val hidden = AutoBrowse.hiddenFolderIds(folders)
        fun visible(entry: QueueEntry): Boolean =
            entry.song.folderId !in hidden && PrivacyFilter.publicSong(entry.song, folders, false) != null
        if (!visible(current)) {
            return MediaSession.MediaItemsWithStartPosition(listOf(privateItem()), 0, startPositionMs)
        }
        val visibleQueue = queue.filter(::visible)
        val rows = SessionTimeline.compose(visibleQueue, currentId)
        val byId = visibleQueue.associateBy { it.queueItem.id }
        val entries = rows.mapNotNull { byId[it.queueItemId] }.ifEmpty { listOf(current) }
        val startIndex = entries.indexOfFirst { it.queueItem.id == currentId }.coerceAtLeast(0)
        return MediaSession.MediaItemsWithStartPosition(
            entries.map { item(it.song, lockScreenArt) },
            startIndex,
            startPositionMs,
        )
    }

    /** True when every item was built by [build] (an empty list is not a resumption). */
    fun isResumption(items: List<MediaItem>): Boolean =
        items.isNotEmpty() && items.all { it.requestMetadata.extras?.getBoolean(EXTRA_RESUMPTION) == true }

    private fun marker() = MediaItem.RequestMetadata.Builder()
        .setExtras(Bundle().apply { putBoolean(EXTRA_RESUMPTION, true) })
        .build()

    private fun item(song: Song, lockScreenArt: Boolean): MediaItem = MediaItem.Builder()
        // [R9.1-02] mediaId = songId, as the live session publishes it.
        .setMediaId(song.id.toString())
        .setRequestMetadata(marker())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(song.title ?: song.fileName)
                .setArtist(song.artist)
                .setAlbumTitle(song.album)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .apply {
                    val durationMs = TrackForgePlayer.playableDurationMs(song)
                    if (durationMs > 0L) setDurationMs(durationMs)
                    if (lockScreenArt) ArtSource.coilModel(song.artSource)?.let { setArtworkUri(Uri.parse(it)) }
                }
                .build(),
        )
        .build()

    private fun privateItem(): MediaItem = MediaItem.Builder()
        .setMediaId(PRIVATE_MEDIA_ID)
        .setRequestMetadata(marker())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("TrackForge")
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build(),
        )
        .build()
}
