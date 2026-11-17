package dev.trackforge.player.core.data.lyrics

import dev.trackforge.player.core.common.LrclibParser
import dev.trackforge.player.core.data.net.OnlineClient
import dev.trackforge.player.core.data.net.OnlineProvider
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §15 LRCLIB get-by-track. Keyless (R21.3-38); user-initiated Fetch, or the opt-in now-playing
 * auto-fetch (R15-06). Goes through the shared [OnlineClient] (R15-09) with the same R15-02
 * User-Agent as MusicBrainz.
 */
@Singleton
class HttpLrclibClient @Inject constructor(
    private val online: OnlineClient,
) : LrclibClient {

    override suspend fun fetch(artist: String?, title: String?, album: String?): Pair<String, Boolean>? {
        val track = title?.trim().orEmpty()
        if (track.isEmpty()) return null
        val q = buildString {
            append("track_name=").append(enc(track))
            artist?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append("&artist_name=").append(enc(it))
            }
            album?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append("&album_name=").append(enc(it))
            }
        }
        val json = online.get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?$q").bodyOrNull ?: return null
        val parsed = LrclibParser.parse(json) ?: return null
        return parsed.body to parsed.synced
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
