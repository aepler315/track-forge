package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.auto.AutoBrowse
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Folder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/** Presentation owns visibility; transport retains the complete persisted queue. */
@Singleton
class PlaybackPresentation @Inject constructor(
    controller: PlaybackController,
    library: LibraryRepository,
    privacy: PrivacyController,
    @ApplicationScope scope: CoroutineScope,
) {
    val phone = combine(controller.session, library.observeAllFolders(), privacy.state) { session, folders, state ->
        project(session, folders, state.revealed)
    }.stateIn(scope, SharingStarted.Eagerly, PlaybackSession())

    val remote = combine(controller.session, library.observeAllFolders()) { session, folders ->
        RemotePlayback(project(session, folders, false, remote = true), session.currentEntry != null)
    }.stateIn(scope, SharingStarted.Eagerly, RemotePlayback())

    private fun project(session: PlaybackSession, folders: List<Folder>, revealed: Boolean, remote: Boolean = false): PlaybackSession {
        val hidden = if (remote) AutoBrowse.hiddenFolderIds(folders) else emptySet()
        fun visible(entry: dev.trackforge.player.core.data.QueueEntry): Boolean =
            entry.song.folderId !in hidden && PrivacyFilter.publicSong(entry.song, folders, revealed) != null
        val current = session.currentEntry?.takeIf(::visible)
        return session.copy(
            currentEntry = current,
            queue = session.queue.filter(::visible),
            playbackState = if (current == null && session.currentEntry != null) {
                session.playbackState.copy(currentQueueItemId = null, contextType = null, contextId = null)
            } else session.playbackState,
            // A hidden current row reveals nothing about itself, its availability included.
            currentUnavailable = session.currentUnavailable.takeIf { current != null },
        )
    }
}

data class RemotePlayback(val session: PlaybackSession = PlaybackSession(), val hasCurrent: Boolean = false)
