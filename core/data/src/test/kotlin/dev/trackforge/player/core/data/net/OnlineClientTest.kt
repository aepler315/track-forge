package dev.trackforge.player.core.data.net

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * The shared online client [R15-09] and its User-Agent [R15-02] ([R21.3-38]): UA format, the
 * app-wide ≤1 req/s MusicBrainz limiter, Retry-After with jitter, and one request at a time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnlineClientTest {

    private class Call(val atMs: Long, val url: String, val headers: Map<String, String>)

    private class FakeTransport(private val scope: TestScope) : OnlineTransport {
        val calls = ArrayList<Call>()
        val script = ArrayDeque<Any>()
        val inFlight = AtomicInteger()
        var maxInFlight = 0

        override fun get(url: String, headers: Map<String, String>): OnlineResponse {
            maxInFlight = maxOf(maxInFlight, inFlight.incrementAndGet())
            try {
                synchronized(calls) { calls += Call(scope.currentTime, url, headers) }
                Thread.sleep(2) // long enough for an overlapping caller to show up
                return when (val next = script.removeFirstOrNull()) {
                    null -> OnlineResponse(200, "ok")
                    is OnlineResponse -> next
                    is Throwable -> throw next
                    else -> error("bad script entry")
                }
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    private fun TestScope.client(transport: OnlineTransport, random: Random = Random(1)) =
        OnlineClient("TrackForge/1.2.3 (https://example.org/contact)", transport, { currentTime }, random)

    private fun mb(n: Int = 0) = OnlineRequest(OnlineProvider.MUSICBRAINZ, "https://musicbrainz.org/ws/2/recording/?n=$n")

    @Test
    fun `user agent is App slash Version then the contact in parentheses`() {
        assertThat(AppIdentity.userAgent("0.1.0-m1")).isEqualTo("TrackForge/0.1.0-m1 (${AppIdentity.CONTACT})")
        assertThat(AppIdentity.userAgent("0.1.0-m1-debug", "mailto:x@example.org"))
            .isEqualTo("TrackForge/0.1.0-m1-debug (mailto:x@example.org)")
        // A version with spaces or slashes cannot break the product token.
        assertThat(AppIdentity.userAgent("1.0 (beta)/2")).isEqualTo("TrackForge/1.0--beta--2 (${AppIdentity.CONTACT})")
        assertThat(AppIdentity.userAgent(null as String?)).startsWith("TrackForge/0 (")
    }

    @Test
    fun `the contact is a real project address, never a placeholder`() {
        assertThat(AppIdentity.CONTACT).matches("(https://[a-z0-9.-]+\\.[a-z]{2,}/\\S+|mailto:\\S+@\\S+\\.\\S+|\\S+@\\S+\\.\\S+)")
        for (placeholder in listOf("@local", "example.", "localhost", "TODO", "placeholder")) {
            assertThat(AppIdentity.CONTACT).doesNotContain(placeholder)
        }
    }

    @Test
    fun `every request carries the client's user agent and a caller cannot replace it`() = runTest {
        val transport = FakeTransport(this)
        val client = client(transport)
        client.get(OnlineRequest(OnlineProvider.LRCLIB, "https://lrclib.net/api/get", mapOf("user-agent" to "curl", "Accept" to "application/json")))
        val headers = transport.calls.single().headers
        assertThat(headers.filterKeys { it.equals("User-Agent", ignoreCase = true) })
            .containsExactly("User-Agent", "TrackForge/1.2.3 (https://example.org/contact)")
        assertThat(headers["Accept"]).isEqualTo("application/json")
    }

    @Test
    fun `MusicBrainz requests start at least one second apart, however they are issued`() = runTest {
        val transport = FakeTransport(this)
        val client = client(transport)
        List(5) { n -> async { client.get(mb(n)) } }.awaitAll()
        val starts = transport.calls.map { it.atMs }
        assertThat(starts).hasSize(5)
        assertThat(starts.zipWithNext().all { (a, b) -> b - a >= 1_000 }).isTrue()
        assertThat(starts.last()).isAtLeast(4_000)
    }

    @Test
    fun `a request after an idle second is not delayed`() = runTest {
        val transport = FakeTransport(this)
        val client = client(transport)
        client.get(mb(1))
        testScheduler.advanceTimeBy(5_000)
        val before = currentTime
        client.get(mb(2))
        assertThat(transport.calls.last().atMs).isEqualTo(before)
    }

    @Test
    fun `the limiter is per provider`() = runTest {
        val transport = FakeTransport(this)
        val client = client(transport)
        client.get(mb())
        client.get(OnlineRequest(OnlineProvider.LRCLIB, "https://lrclib.net/api/get"))
        client.get(OnlineRequest(OnlineProvider.LRCLIB, "https://lrclib.net/api/get"))
        assertThat(transport.calls.map { it.atMs }).containsExactly(0L, 0L, 0L)
    }

    @Test
    fun `requests never overlap, across providers too`() = runTest {
        val transport = FakeTransport(this)
        val client = client(transport)
        val providers = OnlineProvider.entries
        List(20) { n -> async { client.get(OnlineRequest(providers[n % providers.size], "https://h/$n")) } }.awaitAll()
        assertThat(transport.calls).hasSize(20)
        assertThat(transport.maxInFlight).isEqualTo(1)
    }

    @Test
    fun `429 with Retry-After seconds waits at least that long, then retries`() = runTest {
        val transport = FakeTransport(this)
        transport.script += OnlineResponse(429, "", retryAfter = "3")
        val client = client(transport)
        val response = client.get(mb())
        assertThat(response?.status).isEqualTo(200)
        val gap = transport.calls[1].atMs - transport.calls[0].atMs
        assertThat(gap).isAtLeast(3_000)
        assertThat(gap).isAtMost(3_750) // at most 25 % jitter
    }

    @Test
    fun `503 without Retry-After backs off exponentially with jitter`() = runTest {
        val transport = FakeTransport(this)
        transport.script += OnlineResponse(503, "")
        transport.script += OnlineResponse(503, "")
        val client = client(transport)
        assertThat(client.get(OnlineRequest(OnlineProvider.LRCLIB, "https://lrclib.net/x"))?.status).isEqualTo(200)
        val gaps = transport.calls.map { it.atMs }.zipWithNext { a, b -> b - a }
        assertThat(gaps[0]).isIn(1_000L..1_250L)
        assertThat(gaps[1]).isIn(2_000L..2_500L)
    }

    @Test
    fun `it gives up after two retries and returns the last answer`() = runTest {
        val transport = FakeTransport(this)
        repeat(6) { transport.script += OnlineResponse(429, "", retryAfter = "1") }
        val client = client(transport)
        val response = client.get(mb())
        assertThat(response?.status).isEqualTo(429)
        assertThat(transport.calls).hasSize(1 + OnlineClient.MAX_RETRIES)
        assertThat(client.getText(mb())).isNull()
    }

    @Test
    fun `a Retry-After beyond the cap is not waited for`() = runTest {
        val transport = FakeTransport(this)
        transport.script += OnlineResponse(503, "", retryAfter = "3600")
        val client = client(transport)
        assertThat(client.get(mb())?.status).isEqualTo(503)
        assertThat(transport.calls).hasSize(1)
        assertThat(currentTime).isEqualTo(0)
    }

    @Test
    fun `jitter differs between clients so retries do not line up`() = runTest {
        val delays = (1..20).map { seed -> client(FakeTransport(this), Random(seed)).retryDelayMs("10", 0) }
        assertThat(delays.all { it in 10_000L..12_500L }).isTrue()
        assertThat(delays.toSet().size).isGreaterThan(10)
    }

    @Test
    fun `an IO failure is null, other statuses come back as they are, and neither is retried`() = runTest {
        val transport = FakeTransport(this)
        transport.script += IOException("offline")
        transport.script += OnlineResponse(404, "")
        val client = client(transport)
        assertThat(client.get(mb(1))).isNull()
        assertThat(client.get(OnlineRequest(OnlineProvider.LRCLIB, "https://lrclib.net/x"))?.status).isEqualTo(404)
        assertThat(transport.calls).hasSize(2)
    }

    @Test
    fun `a failed request still counts against the limiter`() = runTest {
        val transport = FakeTransport(this)
        transport.script += IOException("offline")
        val client = client(transport)
        client.get(mb(1))
        client.get(mb(2))
        assertThat(transport.calls[1].atMs - transport.calls[0].atMs).isAtLeast(1_000)
    }

    @Test
    fun `Retry-After parses seconds and HTTP dates`() {
        val now = java.time.ZonedDateTime.of(2026, 11, 6, 18, 40, 0, 0, java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        assertThat(OnlineClient.parseRetryAfterMs("120", now)).isEqualTo(120_000)
        assertThat(OnlineClient.parseRetryAfterMs(" 0 ", now)).isEqualTo(0)
        assertThat(OnlineClient.parseRetryAfterMs("Fri, 06 Nov 2026 18:40:30 GMT", now)).isEqualTo(30_000)
        assertThat(OnlineClient.parseRetryAfterMs("Fri, 06 Nov 2026 18:00:00 GMT", now)).isEqualTo(0)
        assertThat(OnlineClient.parseRetryAfterMs(null, now)).isNull()
        assertThat(OnlineClient.parseRetryAfterMs("", now)).isNull()
        assertThat(OnlineClient.parseRetryAfterMs("-5", now)).isNull()
        assertThat(OnlineClient.parseRetryAfterMs("soon", now)).isNull()
        assertThat(OnlineClient.parseRetryAfterMs("99999999999999999999", now)).isNull()
    }

    @Test
    fun `the transport refuses plain http`() {
        val error = runCatching { HttpUrlConnectionTransport.get("http://musicbrainz.org/ws/2/", emptyMap()) }.exceptionOrNull()
        assertThat(error).isInstanceOf(IOException::class.java)
    }
}
