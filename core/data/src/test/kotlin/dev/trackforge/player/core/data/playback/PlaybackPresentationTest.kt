package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.QueueEntry
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.model.*
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackPresentationTest {
    @Test
    fun `hide removes private current queue and context while transport survives`() = runTest {
        val secret = QueueEntry(QueueItem(10, 1, 0, QueueItemSource.APPEND),
            Song(id = 1, folderId = 2, normKey = "secret", fileName = "secret.wav", docUri = "file://secret",
                title = "Secret", artist = null, albumArtist = null, album = null, durationMs = 1000))
        val public = secret.copy(queueItem = secret.queueItem.copy(id = 11, songId = 2),
            song = secret.song.copy(id = 2, folderId = 1, title = "Public"))
        val sessions = MutableStateFlow(PlaybackSession(currentEntry = secret, queue = listOf(secret, public),
            playbackState = PlaybackState(currentQueueItemId = 10, contextType = "folder", contextId = "secret"),
            isPlaying = true))
        val folders = MutableStateFlow(listOf(Folder(id = 1, rootId = 1, relPath = "Public"),
            Folder(id = 2, rootId = 1, relPath = "Secret", flags = FolderFlag.PRIVATE.bit)))
        val privacyState = MutableStateFlow(PrivacyState(revealed = true))
        val controller = mockk<PlaybackController> { every { session } returns sessions }
        val library = mockk<LibraryRepository> { every { observeAllFolders() } returns folders }
        val privacy = mockk<PrivacyController> { every { state } returns privacyState }
        val projection = PlaybackPresentation(controller, library, privacy, backgroundScope)
        runCurrent()
        assertThat(projection.phone.value.currentSong?.id).isEqualTo(1)
        assertThat(projection.remote.value.session.currentSong).isNull()
        assertThat(projection.remote.value.hasCurrent).isTrue()
        privacyState.value = PrivacyState(revealed = false)
        runCurrent()
        assertThat(projection.phone.value.currentSong).isNull()
        assertThat(projection.phone.value.queue.map { it.song.id }).containsExactly(2L)
        assertThat(projection.phone.value.playbackState.contextId).isNull()
        assertThat(projection.phone.value.isPlaying).isTrue()
        folders.value = emptyList()
        runCurrent()
        assertThat(projection.phone.value.queue).isEmpty()
    }

    @Test
    fun `held unavailability is kept for a visible current row and scrubbed for a hidden one`() = runTest {
        val entry = QueueEntry(QueueItem(10, 1, 0, QueueItemSource.APPEND),
            Song(id = 1, folderId = 2, normKey = "k", fileName = "a.wav", docUri = "file://a",
                title = "A", artist = null, albumArtist = null, album = null, durationMs = 1000))
        val sessions = MutableStateFlow(PlaybackSession(currentEntry = entry, queue = listOf(entry),
            playbackState = PlaybackState(currentQueueItemId = 10),
            currentUnavailable = dev.trackforge.player.core.data.SongAvailability.Reason.ROOT_UNAVAILABLE))
        val folders = MutableStateFlow(listOf(Folder(id = 2, rootId = 1, relPath = "A")))
        val privacyState = MutableStateFlow(PrivacyState(revealed = false))
        val controller = mockk<PlaybackController> { every { session } returns sessions }
        val library = mockk<LibraryRepository> { every { observeAllFolders() } returns folders }
        val privacy = mockk<PrivacyController> { every { state } returns privacyState }
        val projection = PlaybackPresentation(controller, library, privacy, backgroundScope)
        runCurrent()
        assertThat(projection.phone.value.currentUnavailable)
            .isEqualTo(dev.trackforge.player.core.data.SongAvailability.Reason.ROOT_UNAVAILABLE)
        folders.value = listOf(Folder(id = 2, rootId = 1, relPath = "A", flags = FolderFlag.PRIVATE.bit))
        runCurrent()
        assertThat(projection.phone.value.currentSong).isNull()
        assertThat(projection.phone.value.currentUnavailable).isNull()
    }
}
