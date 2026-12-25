package dev.trackforge.player.core.data.art

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.data.plex.PlexLibrary
import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** A cover that has to be read out of [docUri] (or asked of its Plex server); [stamp] is the file's mtime. */
data class EmbeddedArt(val docUri: String, val stamp: Long)

/** What the image loader is given for a song's cover (§15, BN-464). */
object SongArt {
    /** An image URI, an [EmbeddedArt], or null for "no cover". */
    fun model(song: Song): Any? {
        ArtSource.coilModel(song.artSource)?.let { return it }
        // A Plex song without a picture in the file still has the cover Plex itself shows.
        val readable = song.artSource?.startsWith(ArtSource.EMBEDDED_PREFIX) == true || PlexUris.isPlex(song.docUri)
        // A cue child's docUri carries a `#cue=N` fragment; the picture is the source file's.
        return if (readable) EmbeddedArt(song.docUri.substringBefore('#'), song.fileMtime) else null
    }
}

/** Reads the picture bytes behind an [EmbeddedArt]. */
@Singleton
class EmbeddedArtReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val plex: PlexLibrary,
) {
    suspend fun read(art: EmbeddedArt): ByteArray? = withContext(Dispatchers.IO) {
        if (PlexUris.isPlex(art.docUri)) {
            try {
                // One small request, where the embedded picture takes several ranges of the file.
                plex.cover(art.docUri)?.let { return@withContext it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w("Plex cover not loaded: %s", e.javaClass.simpleName)
            }
        }
        embedded(art.docUri)
    }

    private fun embedded(docUri: String): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            context.contentResolver.openFileDescriptor(Uri.parse(docUri), "r")?.use {
                retriever.setDataSource(it.fileDescriptor)
                retriever.embeddedPicture
            }
        } catch (e: Exception) {
            // setDataSource throws RuntimeExceptions for files it cannot parse.
            Timber.w("Embedded cover not read: %s", e.javaClass.simpleName)
            null
        } finally {
            retriever.release()
        }
    }
}
