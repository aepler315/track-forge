package dev.trackforge.player.core.data.plex

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRegistry
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** BN-460: Plex sign-in, address choice and transfers; §15 [R15-08], [R15-05]; §5 [R5-17]. */
class PlexClientTest {
    @TempDir lateinit var dir: File
    private val plex = FakePlex(List(5) { "D:\\Music\\Artists\\A\\B\\0$it.flac" })
    private val fx by lazy { PlexFixture(plex, dir) }

    @Test
    fun `sign-in waits for approval, then stores servers only as a secret`() = runBlocking<Unit> {
        plex.approved = false
        val pin = fx.client.startSignIn()
        assertThat(pin.approveUrl).startsWith("https://app.plex.tv/auth#?clientID=${pin.clientId}&code=abcd")
        assertThat(fx.client.completeSignIn(pin)).isFalse()
        assertThat(fx.sessions.get()).isNull()

        plex.approved = true
        assertThat(fx.client.completeSignIn(pin)).isTrue()
        val session = fx.sessions.get()!!
        assertThat(session.servers.map { it.name }).containsExactly("PC")
        assertThat(session.toString() + session.servers).doesNotContain("token")
        assertThat(fx.secrets.values.value.keys).containsExactly(SettingsKeys.PLEX_SESSION)
        assertThat(SettingsRegistry.get(SettingsKeys.PLEX_SESSION)).isNull()
        assertThat(SettingsRegistry.internalSecrets).contains(SettingsKeys.PLEX_SESSION)
    }

    @Test
    fun `an answering local address wins and only it gets the token`() = runBlocking<Unit> {
        fx.signIn()
        plex.answering = setOf(FakePlex.LAN, FakePlex.WAN, FakePlex.RELAY)
        assertThat(fx.client.musicLibraries(FakePlex.ID)).containsExactly(PlexMusicLibrary("3", "Music", listOf("D:\\Music")))
        val withServerToken = plex.requests.filter { it.headers["X-Plex-Token"] == "server-token" }
        assertThat(withServerToken.map { it.url }).containsExactly("${FakePlex.LAN}/library/sections")
        assertThat(plex.requests.none { "token" in it.url.lowercase() }).isTrue()
        assertThat(plex.requests.all { it.url.startsWith("https://") }).isTrue()
    }

    @Test
    fun `away from home the remote address is used, and relay last`() = runBlocking<Unit> {
        fx.signIn()
        plex.answering = setOf(FakePlex.RELAY)
        fx.client.musicLibraries(FakePlex.ID)
        assertThat(plex.requests.last().url).startsWith(FakePlex.RELAY)
        // Relay goes away, the direct remote address works: the cut connection picks again.
        plex.answering = setOf(FakePlex.WAN)
        fx.client.musicLibraries(FakePlex.ID)
        assertThat(plex.requests.last().url).startsWith(FakePlex.WAN)
    }

    @Test
    fun `a replaced server token is fetched again once`() = runBlocking<Unit> {
        fx.signIn()
        plex.serverToken = "new-token"
        assertThat(fx.client.musicLibraries(FakePlex.ID)).hasSize(1)
        assertThat(fx.sessions.server(FakePlex.ID)!!.token).isEqualTo("new-token")
    }

    @Test
    fun `a server without https addresses is refused, never spoken to in cleartext`() = runBlocking<Unit> {
        plex.connections = """{"uri":"http://192.168.1.9:32400","local":true}"""
        fx.signIn()
        val e = assertThrows<PlexException> { runBlocking { fx.client.musicLibraries(FakePlex.ID) } }
        assertThat(e.kind).isEqualTo(PlexException.Kind.NO_SECURE_CONNECTION)
        assertThat(plex.requests.none { it.url.startsWith("http://") }).isTrue()
    }

    @Test
    fun `the PC being off is UNREACHABLE and is not probed again at once`() = runBlocking<Unit> {
        fx.signIn()
        plex.serverUp = false
        val e = assertThrows<PlexException> { runBlocking { fx.client.musicLibraries(FakePlex.ID) } }
        assertThat(e.kind).isEqualTo(PlexException.Kind.UNREACHABLE)
        val sent = plex.requests.size
        assertThrows<PlexException> { runBlocking { fx.client.musicLibraries(FakePlex.ID) } }
        assertThat(plex.requests.size).isEqualTo(sent)
        fx.now += 60_000
        plex.serverUp = true
        assertThat(fx.client.musicLibraries(FakePlex.ID)).hasSize(1)
    }

    @Test
    fun `the listing pages through every track and fails when it ends short`() = runBlocking<Unit> {
        fx.signIn()
        val parts = fx.client.parts(FakePlex.ID, "3")
        assertThat(parts.map { it.path }).containsExactlyElementsIn(List(5) { "D:/Music/Artists/A/B/0$it.flac" })
        assertThat(parts.first().mtime).isEqualTo(1_700_000_000_000)
        assertThat(parts.first().durationMs).isEqualTo(60_500)
        plex.announcedExtra = 1
        assertThrows<PlexException> { runBlocking { fx.client.parts(FakePlex.ID, "3") } }
    }

    @Test
    fun `ranges survive one dropped connection and refuse a wrong answer`() = runBlocking<Unit> {
        fx.signIn()
        val part = fx.client.parts(FakePlex.ID, "3")[1]
        plex.failNextRange = true
        val expected = plex.tracks[1].content
        assertThat(fx.client.range(FakePlex.ID, part, 3, 5)).isEqualTo(expected.copyOfRange(3, 8))
        plex.ignoreRange = true
        assertThrows<PlexException> { runBlocking { fx.client.range(FakePlex.ID, part, 3, 5) } }
        plex.ignoreRange = false
        // The file was replaced on the PC since the listing.
        val stale = part.copy(size = part.size + 1)
        assertThrows<PlexException> { runBlocking { fx.client.range(FakePlex.ID, stale, 3, 5) } }
    }

    @Test
    fun `settings import cannot plant a Plex session`() {
        assertThat(SettingsRegistry.isInternal(SettingsKeys.PLEX_SESSION)).isFalse()
        assertThat(SettingsRegistry.all.none { it.key == SettingsKeys.PLEX_SESSION }).isTrue()
    }
}
