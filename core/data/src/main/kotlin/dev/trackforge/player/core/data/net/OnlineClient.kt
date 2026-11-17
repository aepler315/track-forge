package dev.trackforge.player.core.data.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.IOException
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Providers that share [OnlineClient]. [refillMs] is the per-provider spacing: MusicBrainz is
 * fixed by §15 [R15-09] (serial, ≤1 req/s app-wide); the others use the same conservative
 * 1 req/s until their terms are verified before M2 sign-off (BN-453).
 */
enum class OnlineProvider(val refillMs: Long, val burst: Int = 1) {
    MUSICBRAINZ(1_000),
    COVER_ART_ARCHIVE(1_000),
    LRCLIB(1_000),
    MUSIXMATCH(1_000),
    DISCOGS(1_000),
}

/** Outcome of one logical request (retries included). */
sealed interface OnlineResult {
    data class Success(val code: Int, val body: String) : OnlineResult

    /** A non-2xx answer that is not retried (4xx other than 429), or retries ran out. */
    data class HttpError(val code: Int) : OnlineResult

    /** 429/503 with a `Retry-After` longer than the client waits; the provider cools down until then. */
    data class RateLimited(val retryAfterMs: Long) : OnlineResult

    data class NetworkError(val reason: String) : OnlineResult

    val bodyOrNull: String?
        get() = (this as? Success)?.body
}

/**
 * §15 [R15-09]: the one online client every provider uses.
 *
 * - **Per-provider limiter**: a [TokenBucket] per [OnlineProvider], so MusicBrainz is ≤1 req/s
 *   app-wide whichever screen asks.
 * - **Serial, no fan-out**: each provider's requests run one at a time, and a global lock keeps
 *   at most one request in flight across all providers.
 * - **Retry-After**: 429 and 503 honour `Retry-After` (seconds or HTTP-date) when it is at most
 *   [MAX_RETRY_AFTER_MS]; otherwise the provider cools down for that long and callers get
 *   [OnlineResult.RateLimited] without touching the network. Waits are jittered exponential
 *   backoff, never shorter than the server asked. IO errors retry the same way, up to
 *   [MAX_ATTEMPTS] attempts in all.
 * - **HTTPS only, credentials in headers** (R15-08, R19.10-05): a non-https URL is refused, and
 *   logs carry the provider, host and status only, never the URL query or any header.
 * - **User-Agent** `App/Version (contact)` on every request (R15-02, [UserAgent]).
 *
 * Callers are user-initiated fetches (R15-06); this client adds no background traffic.
 */
@Singleton
class OnlineClient internal constructor(
    private val transport: HttpTransport,
    private val userAgent: () -> String,
    private val clock: OnlineClock,
    private val random: Random,
) {
    @Inject
    constructor(transport: HttpTransport, userAgent: UserAgentProvider) :
        this(transport, { userAgent.value }, OnlineClock.SYSTEM, Random.Default)

    private val inFlight = Mutex()
    private val lanes = OnlineProvider.entries.associateWith { Lane(TokenBucket(it.burst, it.refillMs, clock)) }

    private class Lane(val bucket: TokenBucket) {
        val mutex = Mutex()
        var coolDownUntil: Long? = null
    }

    suspend fun get(
        provider: OnlineProvider,
        url: String,
        headers: Map<String, String> = emptyMap(),
        accept: String = "application/json",
    ): OnlineResult {
        val uri = runCatching { URI(url) }.getOrNull()
        require(uri != null && uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()) {
            "OnlineClient: HTTPS URLs only"
        }
        val host = uri.host
        val request = HttpRequest(
            url = url,
            headers = headers + mapOf("User-Agent" to userAgent(), "Accept" to accept),
        )
        val lane = lanes.getValue(provider)
        return lane.mutex.withLock {
            val now = clock.nowMs()
            lane.coolDownUntil?.let { until ->
                if (now < until) return@withLock OnlineResult.RateLimited(until - now)
            }
            var attempt = 0
            while (true) {
                attempt++
                lane.bucket.acquire()
                val response = try {
                    inFlight.withLock { transport.execute(request) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Timber.w("online %s %s: %s", provider, host, e.javaClass.simpleName)
                    if (attempt >= MAX_ATTEMPTS) return@withLock OnlineResult.NetworkError(e.javaClass.simpleName)
                    clock.sleep(backoffMs(attempt))
                    continue
                }
                val code = response.code
                if (code in 200..299) return@withLock OnlineResult.Success(code, response.body.orEmpty())
                if (code != 429 && code != 503) {
                    Timber.w("online %s %s -> %d", provider, host, code)
                    return@withLock OnlineResult.HttpError(code)
                }
                val retryAfter = parseRetryAfter(response.headers["retry-after"], clock.wallMs())
                Timber.w("online %s %s -> %d (retry-after %s ms)", provider, host, code, retryAfter)
                if (retryAfter != null && retryAfter > MAX_RETRY_AFTER_MS) {
                    lane.coolDownUntil = clock.nowMs() + retryAfter
                    return@withLock OnlineResult.RateLimited(retryAfter)
                }
                if (attempt >= MAX_ATTEMPTS) return@withLock OnlineResult.HttpError(code)
                clock.sleep(maxOf(retryAfter ?: 0L, backoffMs(attempt)))
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
    }

    /** Jittered exponential backoff: base × 2^(attempt−1) plus up to one base of jitter. */
    internal fun backoffMs(attempt: Int): Long {
        val exp = BACKOFF_BASE_MS shl (attempt - 1).coerceIn(0, 6)
        return exp + random.nextLong(BACKOFF_BASE_MS)
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        const val BACKOFF_BASE_MS = 1_000L
        const val MAX_RETRY_AFTER_MS = 30_000L

        /** `Retry-After` as delay-seconds or an HTTP-date; null when absent or unreadable. */
        fun parseRetryAfter(value: String?, nowWallMs: Long): Long? {
            val v = value?.trim().orEmpty()
            if (v.isEmpty()) return null
            v.toLongOrNull()?.let { return (it.coerceAtLeast(0) * 1_000) }
            return runCatching {
                val at = ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (at - nowWallMs).coerceAtLeast(0)
            }.getOrNull()
        }
    }
}
