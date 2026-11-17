package dev.trackforge.player.core.data.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.HttpsURLConnection

/** One GET request. Credentials go in [headers], never in [url] (R15-08, R19.10-05). */
data class HttpRequest(val url: String, val headers: Map<String, String> = emptyMap())

/** [headers] names are lower-case. [body] is null when the server sent none. */
data class HttpResponse(val code: Int, val headers: Map<String, String> = emptyMap(), val body: String? = null)

/**
 * The single network seam under [OnlineClient]: production uses [UrlConnectionTransport],
 * tests a fake. Throws [java.io.IOException] on transport failure.
 */
fun interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

/** HTTPS-only `HttpsURLConnection` transport (cleartext is disabled app-wide, R15-08). */
@Singleton
class UrlConnectionTransport @Inject constructor() : HttpTransport {

    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        val conn = URL(request.url).openConnection() as? HttpsURLConnection
            ?: throw IllegalArgumentException("HTTPS only")
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.instanceFollowRedirects = true
            for ((name, value) in request.headers) conn.setRequestProperty(name, value)
            val code = conn.responseCode
            val headers = conn.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key.lowercase() }
                .mapValues { it.value.lastOrNull().orEmpty() }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }
            HttpResponse(code, headers, body)
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 8_000
    }
}
