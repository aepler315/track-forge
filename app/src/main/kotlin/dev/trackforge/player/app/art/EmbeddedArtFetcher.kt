package dev.trackforge.player.app.art

import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import dev.trackforge.player.core.data.art.EmbeddedArt
import dev.trackforge.player.core.data.art.EmbeddedArtReader
import okio.Buffer

/** Lets Coil load [EmbeddedArt] (BN-464). A file without a picture is an ordinary load error. */
internal class EmbeddedArtFetcher(
    private val art: EmbeddedArt,
    private val options: Options,
    private val reader: EmbeddedArtReader,
) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bytes = checkNotNull(reader.read(art)) { "No embedded picture" }
        return SourceResult(ImageSource(Buffer().write(bytes), options.context), mimeType = null, dataSource = DataSource.DISK)
    }

    class Factory(private val reader: dagger.Lazy<EmbeddedArtReader>) : Fetcher.Factory<EmbeddedArt> {
        override fun create(data: EmbeddedArt, options: Options, imageLoader: ImageLoader): Fetcher =
            EmbeddedArtFetcher(data, options, reader.get())
    }

    /** Memory cache key: the file, and its stamp so a new cover replaces the old one. */
    object Keys : Keyer<EmbeddedArt> {
        override fun key(data: EmbeddedArt, options: Options): String = "embedded:${data.docUri}@${data.stamp}"
    }
}
