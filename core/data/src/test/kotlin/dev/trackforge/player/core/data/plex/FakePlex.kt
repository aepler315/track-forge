package dev.trackforge.player.core.data.plex

import dev.trackforge.player.core.data.secrets.SecretStore
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Collections

internal class MemorySecrets : SecretStore {
    val values = MutableStateFlow<Map<String, String>>(emptyMap())
    override suspend fun get(key: String) = values.value[key]
    override suspend fun put(key: String, value: String?) {
        values.value = if (value == null) values.value - key else values.value + (key to value)
    }
    override fun observePresent(key: String): Flow<Boolean> = values.map { key in it }
    override suspend fun isPresent(key: String) = key in values.value
    override suspend fun migrateFromSettings(settings: SettingsRepository): Set<String> = emptySet()
}

/** plex.tv and one server on a Windows PC, behind the [PlexHttp] seam. */
internal class FakePlex(files: List<String> = emptyList()) : PlexHttp {
    data class Track(val file: String, val content: ByteArray, val stamp: Long = 1_700_000_000)

    var tracks: List<Track> = files.map { Track(it, "content of $it".toByteArray()) }
    var approved = true
    var serverUp = true
    var serverToken = "server-token"
    var announcedExtra = 0
    var ignoreRange = false
    var failNextRange = false
    var connections = """
        {"uri":"$DOCKER","local":true},{"uri":"$LAN","local":true},
        {"uri":"$WAN","local":false},{"uri":"$RELAY","local":false,"relay":true}"""
    var answering = setOf(LAN)
    val requests: MutableList<PlexRequest> = Collections.synchronizedList(mutableListOf())

    override fun exchange(request: PlexRequest, read: (Int, (String) -> String?, InputStream) -> Any?): Any? {
        requests += request
        val url = request.url
        fun reply(status: Int, body: ByteArray, headers: Map<String, String> = emptyMap()) =
            read(status, { headers[it] }, body.inputStream())
        fun reply(json: String) = reply(200, json.toByteArray())

        if (url.startsWith("https://plex.tv/api/v2/pins")) {
            return reply("""{"id":77,"code":"abcd","expiresIn":900,"authToken":${if (approved) "\"account-token\"" else "null"},"trusted":false}""")
        }
        if (url.startsWith("https://plex.tv/api/v2/resources")) {
            return reply(
                """[{"name":"Phone","clientIdentifier":"p","provides":"player","connections":[]},
                {"name":"PC","clientIdentifier":"$ID","provides":"server","owned":true,"accessToken":"$serverToken","connections":[$connections]}]""",
            )
        }
        val base = url.substringBefore("/", missingDelimiterValue = url).let { url.split('/').take(3).joinToString("/") }
        if (!serverUp || base !in answering) throw IOException("connect timed out")
        val path = url.removePrefix(base)
        if (path == "/identity") return reply("{}")
        if (request.headers["X-Plex-Token"] != serverToken) return reply(401, ByteArray(0))
        return when {
            path == "/library/sections" -> reply(
                """{"MediaContainer":{"size":2,"Directory":[
                {"key":"1","type":"movie","title":"Films","Location":[{"id":1,"path":"D:\\Films"}]},
                {"key":"3","type":"artist","title":"Music","Location":[{"id":2,"path":"D:\\Music"}]}]}}""",
            )
            path.startsWith("/library/sections/3/all?type=10") -> {
                val start = request.headers.getValue("X-Plex-Container-Start").toInt()
                val size = minOf(PAGE, request.headers.getValue("X-Plex-Container-Size").toInt())
                val page = tracks.withIndex().drop(start).take(size).joinToString(",") { (i, t) ->
                    val file = t.file.replace("\\", "\\\\")
                    """{"ratingKey":"$i","title":"Plex title $i","grandparentTitle":"Plex artist","parentTitle":"Plex album","index":4,"parentThumb":"/library/metadata/$i/thumb/1",
                    "duration":61000,"Media":[{"id":$i,"Part":[{"id":$i,"key":"/library/parts/$i/${t.stamp}/file.flac","duration":60500,"file":"$file","size":${t.content.size}}]}]}"""
                }
                reply("""{"MediaContainer":{"size":1,"totalSize":${tracks.size + announcedExtra},"Metadata":[$page]}}""")
            }
            path.endsWith("/thumb/1") -> reply(200, "cover ${path.split('/')[3]}".toByteArray())
            path.startsWith("/library/parts/") -> {
                if (failNextRange) { failNextRange = false; throw IOException("reset") }
                val content = tracks[path.split('/')[3].toInt()].content
                if (ignoreRange) return reply(200, content)
                val (from, to) = request.headers.getValue("Range").removePrefix("bytes=").split('-').map { it.toInt() }
                reply(206, content.copyOfRange(from, to + 1), mapOf("Content-Range" to "bytes $from-$to/${content.size}"))
            }
            else -> reply(404, ByteArray(0))
        }
    }

    companion object {
        const val ID = "0123abcd"
        const val AUTHORITY = "dev.TrackForge.player.plexmusic"
        const val DOCKER = "https://172-17-0-1.h.plex.direct:32400"
        const val LAN = "https://192-168-1-9.h.plex.direct:32400"
        const val WAN = "https://81-2-3-4.h.plex.direct:32400"
        const val RELAY = "https://9-9-9-9.h.plex.direct:8443"
        const val PAGE = 2

        fun tree(path: String) = PlexUris.treeUri(AUTHORITY, ID, "3", path)
    }
}

internal class PlexFixture(val plex: FakePlex, dir: File) {
    var now = 1_000_000L
    val secrets = MemorySecrets()
    val sessions = PlexSessionStore(secrets)
    val client = PlexClient(sessions, plex, "TrackForge/test", { now })
    val library = PlexLibrary(client) { dir }

    suspend fun signIn() = check(client.completeSignIn(client.startSignIn()))
}
