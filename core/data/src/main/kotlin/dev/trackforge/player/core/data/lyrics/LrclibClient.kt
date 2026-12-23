package dev.trackforge.player.core.data.lyrics

import dev.trackforge.player.core.common.LrclibParser
import dev.trackforge.player.core.data.net.OnlineClient
import dev.trackforge.player.core.data.net.OnlineProvider
import dev.trackforge.player.core.data.net.OnlineRequest
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * LRCLIB get-by-track (§15 / §31). Keyless; user-initiated Fetch only. Requests go through the
 * shared [OnlineClient] [R15-09], which sets the `App/Version (contact)` User-Agent [R15-02].
 */
@Singleton
class HttpLrclibClient @Inject constructor(
    private val online: OnlineClient,
) : LrclibClient {

    override suspend fun fetch(artist: String?, title: String?, album: String?): Pair<String, Boolean>? {
        val url = requestUrl(artist, title, album) ?: return null
        val json = online.getText(OnlineRequest(OnlineProvider.LRCLIB, url, ACCEPT_JSON)) ?: return null
        val parsed = LrclibParser.parse(json) ?: return null
        return parsed.body to parsed.synced
    }

    companion object {
        private val ACCEPT_JSON = mapOf("Accept" to "application/json")

        /** Null when there is no title to look up. */
        internal fun requestUrl(artist: String?, title: String?, album: String?): String? {
            val track = title?.trim().orEmpty()
            if (track.isEmpty()) return null
            return buildString {
                append("https://lrclib.net/api/get?track_name=").append(enc(track))
                artist?.trim()?.takeIf { it.isNotEmpty() }?.let { append("&artist_name=").append(enc(it)) }
                album?.trim()?.takeIf { it.isNotEmpty() }?.let { append("&album_name=").append(enc(it)) }
            }
        }

        private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
    }
}
