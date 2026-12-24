package dev.trackforge.player.core.data.health

import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Song
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §8.3b [R8.3b-05] (BN-233): playback records a song whose audio could not be decoded in the
 * Library Health "decode failures" bucket (§5 [R5-55]). Writes the existing
 * `library_health_issues` row type DECODE_FAILURE (no schema change), insert-if-absent so a
 * user's Ignore survives.
 */
interface PlaybackHealthReporter {
    /** [playedUri] is the document that failed (a variant's, possibly with a `#cue=N` fragment). */
    suspend fun recordDecodeFailure(song: Song, playedUri: String)

    companion object {
        val None: PlaybackHealthReporter = object : PlaybackHealthReporter {
            override suspend fun recordDecodeFailure(song: Song, playedUri: String) = Unit
        }

        /** The Health row for a playback decode failure: keyed by the document, never the cue child. */
        fun issueFor(song: Song, playedUri: String, nowMs: Long): LibraryHealthIssue = LibraryHealthIssue(
            type = HealthIssueType.DECODE_FAILURE,
            docUri = playedUri.substringBefore('#'),
            relPath = song.relPath ?: song.fileName,
            rootId = song.rootId ?: 0L,
            songId = song.id,
            createdAt = nowMs,
        )
    }
}

@Singleton
class LibraryHealthPlaybackReporter @Inject constructor(
    private val libraryHealthDao: LibraryHealthDao,
) : PlaybackHealthReporter {
    override suspend fun recordDecodeFailure(song: Song, playedUri: String) {
        // A Plex file that would not open almost always means the server is off, not a broken
        // file (BN-460).
        if (PlexUris.isPlex(playedUri)) return
        libraryHealthDao.insertIfAbsent(PlaybackHealthReporter.issueFor(song, playedUri, System.currentTimeMillis()))
    }
}
