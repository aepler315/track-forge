package dev.trackforge.player.core.data.scan

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.engine.audio.NativeTagReader
import java.io.FileNotFoundException
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/** Raw native tag pairs for a document (seam for JVM tests). Null = not readable natively. */
fun interface NativeTagSource {
    fun read(docUri: String): Array<String>?
}

/**
 * §5 R5-11 tag extraction through TagLib (native, fd-based): opens the SAF document read-only,
 * hands the borrowed fd to [NativeTagReader] and maps the result with [TagLibTagMapper].
 *
 * Falls back to [fallback] (the platform MediaMetadataRetriever) per file whenever the native
 * path yields nothing — library not loadable on this ABI, fd not openable, or TagLib unable to
 * parse the file — so a scan only reports a decode failure when both readers fail.
 */
@Singleton
class TagLibTagExtractor internal constructor(
    private val native: NativeTagSource,
    private val fallback: TagExtractor,
) : TagExtractor {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        fallback: MediaMetadataRetrieverTagExtractor,
    ) : this(SafNativeTagSource(context), fallback)

    override suspend fun extract(docUri: String): ExtractedTags? {
        val nativeTags = try {
            TagLibTagMapper.map(native.read(docUri))
        } catch (e: RuntimeException) {
            Timber.w(e, "TagLib read failed for %s", docUri)
            null
        }
        return nativeTags ?: fallback.extract(docUri)
    }
}

/** Opens the document through the ContentResolver and reads it with libtrackforge_tags.so. */
internal class SafNativeTagSource(private val context: Context) : NativeTagSource {
    override fun read(docUri: String): Array<String>? {
        if (!NativeTagReader.isAvailable) return null
        val uri = Uri.parse(docUri)
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                NativeTagReader.read(pfd.fd, displayName(docUri))
            }
        } catch (e: FileNotFoundException) {
            Timber.w(e, "Cannot open %s for tag reading", docUri)
            null
        } catch (e: SecurityException) {
            Timber.w(e, "No permission to read %s", docUri)
            null
        } catch (e: IllegalArgumentException) {
            Timber.w(e, "Bad document URI %s", docUri)
            null
        }
    }

    companion object {
        /**
         * File name for TagLib's extension-based format pick: the last path segment of a
         * document id (`primary:Music/Album/01 Song.flac` → `01 Song.flac`).
         */
        fun displayName(docUri: String): String {
            val segment = Uri.parse(docUri).lastPathSegment ?: docUri
            return segment.substringAfterLast('/').substringAfterLast(':')
        }
    }
}
