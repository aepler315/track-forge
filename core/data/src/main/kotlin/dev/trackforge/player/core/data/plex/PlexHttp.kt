package dev.trackforge.player.core.data.plex

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class PlexRequest(
    val url: String,
    val headers: Map<String, String>,
    val method: String = "GET",
    val connectTimeoutMs: Int = 8_000,
)

/** One HTTP exchange. Blocking; [PlexClient] calls it on the IO dispatcher. */
fun interface PlexHttp {
    /** Calls [read] with the status, a header lookup and the 2xx body (empty stream otherwise). */
    @Throws(IOException::class)
    fun exchange(request: PlexRequest, read: (Int, (String) -> String?, InputStream) -> Any?): Any?
}

/**
 * HTTPS only ([R15-08]), no redirects: the token travels in a header, so it must never follow a
 * redirect to another host. Connections are kept alive (the body is drained, not disconnected),
 * because playback is many small range requests to one server.
 */
internal object HttpsPlexHttp : PlexHttp {
    private const val READ_TIMEOUT_MS = 10_000

    override fun exchange(request: PlexRequest, read: (Int, (String) -> String?, InputStream) -> Any?): Any? {
        val url = URL(request.url)
        if (!url.protocol.equals("https", ignoreCase = true)) throw IOException("HTTPS only")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            instanceFollowRedirects = false
            connectTimeout = request.connectTimeoutMs
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            request.headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        var reusable = false
        try {
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val result = (stream ?: emptyStream()).use {
                read(status, conn::getHeaderField, if (status in 200..299) it else emptyStream())
            }
            reusable = true
            return result
        } finally {
            if (!reusable) conn.disconnect()
        }
    }

    private fun emptyStream(): InputStream = ByteArray(0).inputStream()
}
