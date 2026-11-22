package dev.trackforge.player.core.data.net

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.lyrics.HttpLrclibClient
import dev.trackforge.player.core.data.tags.MusicBrainzLookup
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** MusicBrainz and LRCLIB go through the shared client [R15-09] with its User-Agent [R15-02]. */
class ProviderRequestsTest {

    @Test
    fun `LRCLIB fetch goes through the shared client and parses the answer`() = runTest {
        val seen = ArrayList<Pair<String, Map<String, String>>>()
        val transport = OnlineTransport { url, headers ->
            seen += url to headers
            OnlineResponse(200, """{"syncedLyrics":"[00:01.00]Hello","plainLyrics":"Hello"}""")
        }
        val client = OnlineClient("TrackForge/9 (https://example.org/c)", transport, { 0L }, Random(1))
        val got = HttpLrclibClient(client).fetch("Sigur Rós", "Hoppípolla", "Takk…")
        assertThat(got).isEqualTo("[00:01.00]Hello" to true)
        val (url, headers) = seen.single()
        assertThat(url).isEqualTo(
            "https://lrclib.net/api/get?track_name=Hopp%C3%ADpolla&artist_name=Sigur+R%C3%B3s&album_name=Takk%E2%80%A6",
        )
        assertThat(headers["User-Agent"]).isEqualTo("TrackForge/9 (https://example.org/c)")
    }

    @Test
    fun `LRCLIB makes no request without a title, and a failure is null`() = runTest {
        var calls = 0
        val client = OnlineClient("ua", { _, _ -> calls++; OnlineResponse(404, "") }, { 0L }, Random(1))
        assertThat(HttpLrclibClient(client).fetch("Artist", "  ", null)).isNull()
        assertThat(calls).isEqualTo(0)
        assertThat(HttpLrclibClient(client).fetch("Artist", "Song", null)).isNull()
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `MusicBrainz request url is https, json, limited, and query-encoded`() {
        assertThat(MusicBrainzLookup.requestUrl("recording:\"Paint It Black\" AND artist:\"The Rolling Stones\""))
            .isEqualTo(
                "https://musicbrainz.org/ws/2/recording/?query=recording%3A%22Paint+It+Black%22+AND+" +
                    "artist%3A%22The+Rolling+Stones%22&fmt=json&limit=5",
            )
    }

    @Test
    fun `a quote or backslash in a tag cannot close the Lucene phrase`() {
        assertThat(MusicBrainzLookup.quoted("7\" Mix")).isEqualTo("7\\\" Mix")
        assertThat(MusicBrainzLookup.quoted("AC\\DC ")).isEqualTo("AC\\\\DC")
    }
}
