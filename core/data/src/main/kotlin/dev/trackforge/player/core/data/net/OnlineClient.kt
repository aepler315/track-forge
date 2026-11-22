package dev.trackforge.player.core.data.net

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * An online service the app talks to, with the minimum spacing between two requests to it
 * [R15-09]. MusicBrainz allows one request per second per application; Discogs allows 60 per
 * minute for authenticated clients. The others publish no fixed rate, and the single request
 * lane of [OnlineClient] already keeps them serial.
 */
enum class OnlineProvider(val minIntervalMs: Long) {
    MUSICBRAINZ(1_000),
    COVER_ART_ARCHIVE(0),
    DISCOGS(1_000),
    LRCLIB(0),
    MUSIXMATCH(0),
}

data class OnlineRequest(
    val provider: OnlineProvider,
    val url: String,
    /** Extra headers. `User-Agent` is set by the client and cannot be overridden here. */
    val headers: Map<String, String> = emptyMap(),
)

/** What the transport saw: a status, the body text (empty on failure), and `Retry-After`. */
data class OnlineResponse(
    val status: Int,
    val body: String,
    val retryAfter: String? = null,
) {
    val isSuccess: Boolean get() = status in 200..299
}

/** One HTTP GET. Blocking; [OnlineClient] calls it on the IO dispatcher. */
fun interface OnlineTransport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>): OnlineResponse
}

/**
 * The one online client every provider shares [R15-09].
 *
 * - **Serial.** One request at a time across all providers: a single lane, so no call site can
 *   fan requests out in parallel.
 * - **Per-provider spacing.** A request waits until [OnlineProvider.minIntervalMs] has passed
 *   since the previous request to the same provider started (MusicBrainz ≤1 req/s app-wide).
 * - **Back-off.** On 429 or 503 it waits for `Retry-After` (seconds or an HTTP date), or an
 *   exponential delay when the header is missing, plus jitter, and retries up to [MAX_RETRIES]
 *   times. A wait longer than [MAX_RETRY_WAIT_MS] is not served: the caller gets the 429/503
 *   back, since every fetch here is user-initiated and nobody waits minutes for a button.
 * - **User-Agent.** Every request carries [userAgent], `App/Version (contact)` [R15-02].
 *
 * Failures never throw (other than cancellation): the caller gets null for an I/O error, or the
 * non-2xx [OnlineResponse].
 */
@Singleton
class OnlineClient internal constructor(
    val userAgent: String,
    private val transport: OnlineTransport,
    private val nowMs: () -> Long,
    private val random: Random,
) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        userAgent = AppIdentity.userAgent(context),
        transport = HttpUrlConnectionTransport,
        nowMs = System::currentTimeMillis,
        random = Random.Default,
    )

    private val lane = Mutex()
    private val lastStartAt = HashMap<OnlineProvider, Long>()

    /** Null on an I/O failure; otherwise the final response, which may be a non-2xx one. */
    suspend fun get(request: OnlineRequest): OnlineResponse? = lane.withLock { execute(request) }

    private suspend fun execute(request: OnlineRequest): OnlineResponse? {
        val headers = request.headers.filterKeys { !it.equals(HEADER_USER_AGENT, ignoreCase = true) } +
            (HEADER_USER_AGENT to userAgent)
        var attempt = 0
        while (true) {
            awaitSlot(request.provider)
            val response = try {
                withContext(Dispatchers.IO) { transport.get(request.url, headers) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Timber.w(t, "%s request failed", request.provider)
                return null
            }
            if (response.status != 429 && response.status != 503) return response
            if (attempt >= MAX_RETRIES) return response
            val wait = retryDelayMs(response.retryAfter, attempt)
            if (wait > MAX_RETRY_WAIT_MS) {
                Timber.w("%s asked to retry after %d ms; not waiting", request.provider, wait)
                return response
            }
            delay(wait)
            attempt++
        }
    }

    /** Body of a 2xx answer, else null. */
    suspend fun getText(request: OnlineRequest): String? = get(request)?.takeIf { it.isSuccess }?.body

    private suspend fun awaitSlot(provider: OnlineProvider) {
        val last = lastStartAt[provider]
        if (last != null && provider.minIntervalMs > 0) {
            val wait = provider.minIntervalMs - (nowMs() - last)
            if (wait > 0) delay(wait)
        }
        lastStartAt[provider] = nowMs()
    }

    /** `Retry-After` when the server sent one, else 1 s, 2 s, 4 s…; plus up to 25 % jitter. */
    internal fun retryDelayMs(retryAfter: String?, attempt: Int): Long {
        val base = parseRetryAfterMs(retryAfter, nowMs()) ?: (BASE_BACKOFF_MS shl attempt.coerceIn(0, 6))
        val jitter = if (base > 0) random.nextLong(0, base / 4 + 1) else 0
        return base + jitter
    }

    companion object {
        const val HEADER_USER_AGENT = "User-Agent"
        const val MAX_RETRIES = 2
        const val MAX_RETRY_WAIT_MS = 30_000L
        const val BASE_BACKOFF_MS = 1_000L

        /**
         * `Retry-After` as milliseconds from [nowMs]: delta-seconds, or an HTTP date. Null when
         * absent or unreadable; never negative.
         */
        fun parseRetryAfterMs(value: String?, nowMs: Long): Long? {
            val text = value?.trim().orEmpty()
            if (text.isEmpty()) return null
            text.toLongOrNull()?.let { seconds ->
                return if (seconds < 0) null else seconds.coerceAtMost(Long.MAX_VALUE / 1_000) * 1_000
            }
            return runCatching {
                val at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (at - nowMs).coerceAtLeast(0)
            }.getOrNull()
        }
    }
}

/** [OnlineTransport] on `HttpURLConnection`: HTTPS only, 8 s timeouts, no redirects off HTTPS. */
internal object HttpUrlConnectionTransport : OnlineTransport {

    private const val TIMEOUT_MS = 8_000

    override fun get(url: String, headers: Map<String, String>): OnlineResponse {
        val parsed = URL(url)
        if (!parsed.protocol.equals("https", ignoreCase = true)) throw IOException("HTTPS only: ${parsed.protocol}")
        val conn = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        try {
            val status = conn.responseCode
            val body = if (status in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
            return OnlineResponse(status, body, conn.getHeaderField("Retry-After"))
        } finally {
            conn.disconnect()
        }
    }
}
