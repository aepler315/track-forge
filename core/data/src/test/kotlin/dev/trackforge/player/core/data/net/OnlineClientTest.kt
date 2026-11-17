package dev.trackforge.player.core.data.net

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * §15 [R15-09] / [R15-02] / §21.3 [R21.3-38]: shared online client: UA format, ≤1 req/s token
 * bucket for MusicBrainz, Retry-After, serial with no parallel fan-out, HTTPS only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineClientTest {

    private class Recorded(val atMs: Long, val request: HttpRequest)

    /** Fake transport: records the virtual time of each call and answers from [script]. */
    private class FakeTransport(
        private val scope: TestScope,
        private val latencyMs: Long = 0,
        private val script: (Int) -> HttpResponse = { HttpResponse(200, body = "ok") },
    ) : HttpTransport {
        val calls = mutableListOf<Recorded>()
        var inFlight = 0
        var maxInFlight = 0

        override suspend fun execute(request: HttpRequest): HttpResponse {
            calls += Recorded(scope.testScheduler.currentTime, request)
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                if (latencyMs > 0) delay(latencyMs)
                return script(calls.size)
            } finally {
                inFlight--
            }
        }
    }

    private fun TestScope.clock(wallBase: Long = 1_700_000_000_000L) = object : OnlineClock {
        override fun nowMs(): Long = testScheduler.currentTime
        override fun wallMs(): Long = wallBase + testScheduler.currentTime
    }

    private fun TestScope.client(transport: HttpTransport, wallBase: Long = 1_700_000_000_000L) =
        OnlineClient(transport, { UA }, clock(wallBase), Random(42))

    @Test
    fun `user agent is App slash version with a contact`() {
        val ua = UserAgent.format("0.1.0-m1")
        assertThat(ua).isEqualTo("TrackForge/0.1.0-m1 (${AppIdentity.CONTACT})")
        assertThat(ua).matches(UserAgent.FORMAT.pattern)
        // Debug suffixes stay one token; odd characters cannot break the format.
        assertThat(UserAgent.format("0.1.0-m1-debug")).matches(UserAgent.FORMAT.pattern)
        assertThat(UserAgent.format("1.0 (beta)/x")).matches(UserAgent.FORMAT.pattern)
        assertThat(UserAgent.format(null)).isEqualTo("TrackForge/0 (${AppIdentity.CONTACT})")
        // R15-02: never a placeholder contact.
        assertThat(AppIdentity.CONTACT).startsWith("https://")
        assertThat(AppIdentity.CONTACT).doesNotContain("example")
        assertThat(AppIdentity.CONTACT).doesNotContain("@local")
    }

    @Test
    fun `every request carries the user agent and accept header`() = runTest {
        val transport = FakeTransport(this)
        client(transport).get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?track_name=x")
        val headers = transport.calls.single().request.headers
        assertThat(headers["User-Agent"]).isEqualTo(UA)
        assertThat(headers["Accept"]).isEqualTo("application/json")
    }

    @Test
    fun `musicbrainz is at most one request per second`() = runTest {
        val transport = FakeTransport(this)
        val client = client(transport)
        repeat(5) { client.get(OnlineProvider.MUSICBRAINZ, "https://musicbrainz.org/ws/2/recording/?query=$it") }
        val times = transport.calls.map { it.atMs }
        assertThat(times).hasSize(5)
        assertThat(times.zipWithNext { a, b -> b - a }.all { it >= 1_000 }).isTrue()
        assertThat(times.first()).isEqualTo(0)
    }

    @Test
    fun `token bucket refills one token per interval and caps the burst`() = runTest {
        val bucket = TokenBucket(capacity = 1, refillMs = 1_000, clock = clock())
        assertThat(bucket.waitMs()).isEqualTo(0)
        bucket.acquire()
        assertThat(bucket.waitMs()).isEqualTo(1_000)
        testScheduler.advanceTimeBy(400)
        assertThat(bucket.waitMs()).isEqualTo(600)
        testScheduler.advanceTimeBy(10_000)
        bucket.acquire()
        // A long idle period does not bank more than one token.
        assertThat(bucket.waitMs()).isEqualTo(1_000)
    }

    @Test
    fun `concurrent callers are serialised and never in flight together`() = runTest {
        val transport = FakeTransport(this, latencyMs = 300)
        val client = client(transport)
        val urls = listOf(
            OnlineProvider.MUSICBRAINZ to "https://musicbrainz.org/ws/2/a",
            OnlineProvider.MUSICBRAINZ to "https://musicbrainz.org/ws/2/b",
            OnlineProvider.LRCLIB to "https://lrclib.net/api/get?x",
            OnlineProvider.DISCOGS to "https://api.discogs.com/x",
        )
        val results = urls.map { (p, u) -> async { client.get(p, u) } }.awaitAll()
        assertThat(results.all { it is OnlineResult.Success }).isTrue()
        assertThat(transport.maxInFlight).isEqualTo(1)
        val mb = transport.calls.filter { it.request.url.contains("musicbrainz") }.map { it.atMs }
        assertThat(mb[1] - mb[0]).isAtLeast(1_000)
    }

    @Test
    fun `503 with Retry-After seconds waits at least that long, then succeeds`() = runTest {
        val transport = FakeTransport(this) { n ->
            if (n == 1) HttpResponse(503, mapOf("retry-after" to "5")) else HttpResponse(200, body = "done")
        }
        val result = client(transport).get(OnlineProvider.MUSICBRAINZ, "https://musicbrainz.org/ws/2/x")
        assertThat(result).isEqualTo(OnlineResult.Success(200, "done"))
        assertThat(transport.calls[1].atMs - transport.calls[0].atMs).isAtLeast(5_000)
    }

    @Test
    fun `429 with an HTTP-date Retry-After is honoured`() = runTest {
        val wallBase = 1_700_000_000_000L
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.ofEpochMilli(wallBase + 8_000).atOffset(ZoneOffset.UTC))
        val transport = FakeTransport(this) { n ->
            if (n == 1) HttpResponse(429, mapOf("retry-after" to date)) else HttpResponse(200, body = "ok")
        }
        client(transport, wallBase).get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?x")
        assertThat(transport.calls[1].atMs - transport.calls[0].atMs).isAtLeast(8_000)
    }

    @Test
    fun `429 without Retry-After backs off with jitter and gives up after max attempts`() = runTest {
        val transport = FakeTransport(this) { HttpResponse(429) }
        val result = client(transport).get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?x")
        assertThat(result).isEqualTo(OnlineResult.HttpError(429))
        assertThat(transport.calls).hasSize(OnlineClient.MAX_ATTEMPTS)
        val gaps = transport.calls.map { it.atMs }.zipWithNext { a, b -> b - a }
        // Exponential: ≥1 s then ≥2 s, each with < 1 s of jitter on top.
        assertThat(gaps[0]).isIn(com.google.common.collect.Range.closedOpen(1_000L, 2_000L))
        assertThat(gaps[1]).isIn(com.google.common.collect.Range.closedOpen(2_000L, 3_000L))
    }

    @Test
    fun `a long Retry-After cools the provider down without more network calls`() = runTest {
        val urls = mutableListOf<String>()
        val transport = HttpTransport { req ->
            urls += req.url
            if ("musicbrainz" in req.url) HttpResponse(503, mapOf("retry-after" to "120")) else HttpResponse(200, body = "ok")
        }
        val client = client(transport)
        val first = client.get(OnlineProvider.MUSICBRAINZ, "https://musicbrainz.org/ws/2/x")
        assertThat(first).isEqualTo(OnlineResult.RateLimited(120_000))
        val second = client.get(OnlineProvider.MUSICBRAINZ, "https://musicbrainz.org/ws/2/y")
        assertThat(second).isInstanceOf(OnlineResult.RateLimited::class.java)
        assertThat(urls).hasSize(1)
        // Other providers are not blocked by MusicBrainz's cool-down.
        assertThat(client.get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?x"))
            .isInstanceOf(OnlineResult.Success::class.java)
        assertThat(urls).hasSize(2)
    }

    @Test
    fun `io errors retry then report a network error`() = runTest {
        var n = 0
        val transport = HttpTransport { n++; throw IOException("down") }
        val result = client(transport).get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?x")
        assertThat(result).isEqualTo(OnlineResult.NetworkError("IOException"))
        assertThat(n).isEqualTo(OnlineClient.MAX_ATTEMPTS)
    }

    @Test
    fun `404 is returned at once without retry`() = runTest {
        val transport = FakeTransport(this) { HttpResponse(404) }
        assertThat(client(transport).get(OnlineProvider.LRCLIB, "https://lrclib.net/api/get?x"))
            .isEqualTo(OnlineResult.HttpError(404))
        assertThat(transport.calls).hasSize(1)
    }

    /** R15-08 / R19.10-05: HTTPS only. */
    @Test
    fun `cleartext urls are refused`() = runTest {
        val transport = FakeTransport(this)
        assertThrows<IllegalArgumentException> {
            client(transport).get(OnlineProvider.LRCLIB, "http://lrclib.net/api/get?x")
        }
        assertThat(transport.calls).isEmpty()
    }

    @Test
    fun `retry-after parsing handles seconds, dates and garbage`() {
        assertThat(OnlineClient.parseRetryAfter("7", 0)).isEqualTo(7_000)
        assertThat(OnlineClient.parseRetryAfter(" ", 0)).isNull()
        assertThat(OnlineClient.parseRetryAfter("soon", 0)).isNull()
        assertThat(OnlineClient.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT", 1_445_412_470_000)).isEqualTo(10_000)
        assertThat(OnlineClient.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT", 1_445_412_490_000)).isEqualTo(0)
    }

    private companion object {
        const val UA = "TrackForge/9.9 (https://example.test/contact)"
    }
}
