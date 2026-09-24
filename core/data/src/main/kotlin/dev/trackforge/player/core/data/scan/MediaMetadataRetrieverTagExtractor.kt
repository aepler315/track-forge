package dev.trackforge.player.core.data.scan

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/**
 * Interim [TagExtractor] backed by the platform's [MediaMetadataRetriever]. §5/§8/§15 mandate
 * TagLib (native, fd-based, also parses ReplayGain/R128 tags) for this job; that lands once
 * engine:audio vendors third_party/taglib. This gets the scan pipeline running end-to-end
 * without blocking on that vendoring — swap the [TagExtractor] Hilt binding for a native
 * TagLib-backed implementation later; no call sites need to change.
 */
@Singleton
class MediaMetadataRetrieverTagExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) : TagExtractor {

    override suspend fun extract(docUri: String): ExtractedTags? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(docUri))
            val trackNumberField = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            val discNumberField = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
            ExtractedTags(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                trackNo = trackNumberField?.substringBefore('/')?.toIntOrNull(),
                trackTotal = trackNumberField?.substringAfter('/', missingDelimiterValue = "")?.toIntOrNull(),
                discNo = discNumberField?.substringBefore('/')?.toIntOrNull(),
                year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.toIntOrNull(),
                genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE),
                composer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER),
                comment = null,
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                codec = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                sampleRate = null,
                bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull(),
                channels = null,
                hasEmbeddedArt = retriever.embeddedPicture != null,
                // MMR has no public lyrics key (METADATA_KEY_LYRICS is hidden / not in the
                // compile SDK). TagLib supplies USLT/LYRICS once vendored (§15).
                lyrics = null,
            )
        } catch (e: RuntimeException) {
            Timber.w(e, "Failed to extract tags for %s", docUri)
            null
        } finally {
            retriever.release()
        }
    }
}
