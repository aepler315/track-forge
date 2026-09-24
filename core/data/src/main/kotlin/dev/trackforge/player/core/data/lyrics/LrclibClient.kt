package dev.trackforge.player.core.data.lyrics

import dev.trackforge.player.core.common.LrclibParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** LRCLIB get-by-track (§15 / §31). Keyless; user-initiated Fetch only. */
@Singleton
class HttpLrclibClient @Inject constructor() : LrclibClient {

    override suspend fun fetch(artist: String?, title: String?, album: String?): Pair<String, Boolean>? =
        withContext(Dispatchers.IO) {
            val track = title?.trim().orEmpty()
            if (track.isEmpty()) return@withContext null
            val q = buildString {
                append("track_name=").append(enc(track))
                artist?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    append("&artist_name=").append(enc(it))
                }
                album?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    append("&album_name=").append(enc(it))
                }
            }
            val url = URL("https://lrclib.net/api/get?$q")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = LrclibParser.parse(json) ?: return@withContext null
                parsed.body to parsed.synced
            } catch (t: Throwable) {
                Timber.w(t, "LRCLIB fetch failed")
                null
            } finally {
                conn.disconnect()
            }
        }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        const val USER_AGENT = "TrackForge/0.1.0 (trackforge@local)"
    }
}
