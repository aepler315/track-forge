package dev.trackforge.player.core.data.health

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Song
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §8.3b [R8.3b-05] / §5 [R5-55] (BN-233): playback writes the existing DECODE_FAILURE Health row. */
class PlaybackHealthReporterTest {

    private fun song(relPath: String? = "Albums/A/01.flac", rootId: Long? = 3L) = Song(
        id = 42,
        folderId = 1,
        normKey = "k",
        fileName = "01.flac",
        docUri = "content://doc/01",
        title = "One",
        artist = null,
        albumArtist = null,
        album = null,
        durationMs = 1_000,
        addedAt = 0,
        fileMtime = 0,
        fileSize = 0,
        rootId = rootId,
        relPath = relPath,
    )

    @Test
    fun `the row is keyed by the document, not the cue child, and points at the song`() {
        val issue = PlaybackHealthReporter.issueFor(song(), "content://doc/image#cue=3", nowMs = 99)
        assertThat(issue.type).isEqualTo(HealthIssueType.DECODE_FAILURE)
        assertThat(issue.docUri).isEqualTo("content://doc/image")
        assertThat(issue.relPath).isEqualTo("Albums/A/01.flac")
        assertThat(issue.rootId).isEqualTo(3L)
        assertThat(issue.songId).isEqualTo(42L)
        assertThat(issue.ignored).isFalse()
        assertThat(issue.createdAt).isEqualTo(99L)
        // Older rows without a relPath / root still produce a valid record.
        val bare = PlaybackHealthReporter.issueFor(song(relPath = null, rootId = null), "content://doc/01", 0)
        assertThat(bare.relPath).isEqualTo("01.flac")
        assertThat(bare.rootId).isEqualTo(0L)
    }

    @Test
    fun `the reporter inserts if absent so a user's Ignore survives`() = runTest {
        val inserted = mutableListOf<LibraryHealthIssue>()
        val dao = mockk<LibraryHealthDao>()
        coEvery { dao.insertIfAbsent(any()) } answers { inserted += firstArg<LibraryHealthIssue>(); 1L }
        LibraryHealthPlaybackReporter(dao).recordDecodeFailure(song(), "content://doc/variant")
        assertThat(inserted.single().docUri).isEqualTo("content://doc/variant")
        assertThat(inserted.single().type).isEqualTo(HealthIssueType.DECODE_FAILURE)
    }
}
