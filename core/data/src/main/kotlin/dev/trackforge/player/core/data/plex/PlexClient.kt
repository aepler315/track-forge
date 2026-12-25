package dev.trackforge.player.core.data.plex

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.net.AppIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.decodeFromStream
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Talks to plex.tv (sign-in, server list) and to the user's own Plex Media Server (library
 * listing, file ranges). BN-460, owner-requested.
 *
 * It does not go through the serial `OnlineClient` lane ([R15-09]): that lane rate-limits public
 * metadata services, while this is the user's own server and playback needs ranges of several
 * stems at once. Every request is HTTPS ([R15-08]); Plex gives each server a certificate for
 * `*.<hash>.plex.direct`, valid in the system trust store. Tokens go in a header, never in a URL
 * or a log line.
 */
@Singleton
class PlexClient internal constructor(
    private val sessions: PlexSessionStore,
    private val http: PlexHttp,
    private val userAgent: String,
    private val nowMs: () -> Long,
) {
    @Inject
    constructor(@ApplicationContext context: Context, sessions: PlexSessionStore) :
        this(sessions, HttpsPlexHttp, AppIdentity.userAgent(context), System::currentTimeMillis)

    private val resolveLock = Mutex()
    private val baseUrls = ConcurrentHashMap<String, String>()
    private val unreachableAt = ConcurrentHashMap<String, Long>()
    private var refreshedAt = 0L

    // --- plex.tv -------------------------------------------------------------------------------

    suspend fun startSignIn(): PlexPin {
        val clientId = sessions.get()?.clientId ?: UUID.randomUUID().toString()
        val pin = json(PlexRequest("$PLEX_TV/pins?strong=true", headers(clientId, null), method = "POST"), WirePin.serializer())
        return PlexPin(pin.id, pin.code, clientId, pin.expiresIn)
    }

    /**
     * Asks once whether [pin] was approved; true when it was and the servers are stored. Throws
     * NOT_FOUND once the PIN has expired.
     */
    suspend fun completeSignIn(pin: PlexPin): Boolean {
        val answer = json(PlexRequest("$PLEX_TV/pins/${pin.id}", headers(pin.clientId, null)), WirePin.serializer())
        val token = answer.authToken?.takeIf { it.isNotBlank() } ?: return false
        sessions.put(PlexSession(pin.clientId, token, fetchServers(pin.clientId, token)))
        resetConnections()
        return true
    }

    suspend fun signOut() {
        sessions.clear()
        resetConnections()
    }

    /** Re-reads the server list (addresses and server tokens change over time). */
    suspend fun refreshServers(): List<PlexServer> {
        val session = sessions.get() ?: throw PlexException(PlexException.Kind.UNAUTHORIZED, "Not signed in to Plex")
        val servers = fetchServers(session.clientId, session.accountToken)
        sessions.put(session.copy(servers = servers))
        resetConnections()
        refreshedAt = nowMs()
        return servers
    }

    private suspend fun fetchServers(clientId: String, token: String): List<PlexServer> =
        json(
            PlexRequest("$PLEX_TV/resources?includeHttps=1&includeRelay=1", headers(clientId, token)),
            ListSerializer(WireResource.serializer()),
        ).filter { "server" in it.provides.split(',') && it.clientIdentifier.isNotBlank() }
            .map { PlexServer(it.clientIdentifier, it.name, it.accessToken ?: token, it.connections) }

    // --- The user's server -----------------------------------------------------------------------

    suspend fun musicLibraries(serverId: String): List<PlexMusicLibrary> = onServer(serverId) { base, headers ->
        json(PlexRequest("$base/library/sections", headers), WireEnvelope.serializer()).container.directories
            .filter { it.type == "artist" }
            .map { dir -> PlexMusicLibrary(dir.key, dir.title, dir.locations.map { it.path }.filter { it.isNotBlank() }) }
    }

    /**
     * Every audio file of a music library. All or nothing: a listing that ends short of the
     * announced total throws, because a missing entry would read as a deleted file ([R5-17]).
     */
    suspend fun parts(serverId: String, sectionId: String): List<PlexPart> = coroutineScope {
        val first = page(serverId, sectionId, 0, PAGE_SIZE)
        val total = first.totalSize ?: first.metadata.size
        val step = first.metadata.size
        if (step == 0 && total > 0) throw endedShort(0, total)
        // The rest a few pages at a time: a big library is many slow pages (BN-468).
        val gate = Semaphore(PARALLEL_PAGES)
        val rest = if (step == 0) emptyList() else (step until total step step).map { from ->
            async { gate.withPermit { tracks(serverId, sectionId, from, minOf(from + step, total), total) } }
        }.awaitAll()
        val parts = LinkedHashMap<String, PlexPart>()
        for (track in first.metadata + rest.flatten()) for (part in track.media.flatMap { it.parts }) {
            if (part.file.isBlank() || !part.key.startsWith("/")) continue
            val path = PlexUris.normalizePath(part.file)
            parts[path] = PlexPart(
                path = path,
                key = part.key,
                size = part.size,
                durationMs = part.duration.takeIf { it > 0 } ?: track.duration,
                title = track.title,
                artist = track.originalTitle ?: track.grandparentTitle,
                album = track.parentTitle,
                trackNo = track.index,
                discNo = track.parentIndex,
                thumb = (track.thumb ?: track.parentThumb)?.takeIf { it.startsWith("/") },
                albumArtist = track.grandparentTitle,
            )
        }
        parts.values.toList()
    }

    /** Tracks [from] until [to]; a server may answer with fewer per page than it was asked for. */
    private suspend fun tracks(serverId: String, sectionId: String, from: Int, to: Int, total: Int): List<WireTrack> {
        val tracks = ArrayList<WireTrack>(to - from)
        while (from + tracks.size < to) {
            val page = page(serverId, sectionId, from + tracks.size, to - from - tracks.size).metadata
            if (page.isEmpty()) throw endedShort(from + tracks.size, total)
            tracks += page
        }
        return tracks
    }

    private fun endedShort(at: Int, total: Int) =
        PlexException(PlexException.Kind.SERVER_ERROR, "Library listing stopped at $at of $total tracks")

    private suspend fun page(serverId: String, sectionId: String, start: Int, size: Int): WireContainer =
        onServer(serverId) { base, headers ->
            json(
                PlexRequest(
                    "$base/library/sections/$sectionId/all?type=$TYPE_TRACK",
                    headers + mapOf("X-Plex-Container-Start" to "$start", "X-Plex-Container-Size" to "$size"),
                ),
                WireEnvelope.serializer(),
            ).container
        }

    /** Exactly [length] bytes of the original file from [offset]. */
    suspend fun range(serverId: String, part: PlexPart, offset: Long, length: Int): ByteArray =
        onServer(serverId) { base, headers ->
            val request = PlexRequest(
                base + part.key,
                headers + mapOf("Range" to "bytes=$offset-${offset + length - 1}", "Accept" to "*/*", "Accept-Encoding" to "identity"),
            )
            send(request) { status, header, body ->
                val wholeFile = status == 200 && offset == 0L
                if (status != 206 && !wholeFile) {
                    throw PlexException(PlexException.Kind.SERVER_ERROR, "Server ignored the byte range (HTTP $status)")
                }
                val total = header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()
                if (total != null && total != part.size) {
                    throw PlexException(PlexException.Kind.NOT_FOUND, "The file changed on the server; scan again")
                }
                readExactly(body, length)
            }
        }

    /** A cover image ([PlexPart.thumb]); null when it is larger than [MAX_IMAGE_BYTES]. */
    suspend fun image(serverId: String, path: String): ByteArray? = onServer(serverId) { base, headers ->
        send(PlexRequest(base + path, headers + mapOf("Accept" to "image/*"))) { _, _, body ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() <= MAX_IMAGE_BYTES) {
                val n = body.read(buffer)
                if (n < 0) return@send out.toByteArray().takeIf { it.isNotEmpty() }
                out.write(buffer, 0, n)
            }
            null
        }
    }

    /** True when the server answers and still accepts the token. */
    suspend fun isReachable(serverId: String): Boolean = try {
        musicLibraries(serverId)
        true
    } catch (e: IOException) {
        false
    }

    /**
     * Runs [block] against a working address of the server. A cut connection is retried once on a
     * freshly picked address (the phone moved between Wi-Fi and mobile data); when no address
     * answers or the token is refused, the server list is re-read from plex.tv once.
     */
    private suspend fun <T> onServer(serverId: String, block: suspend (String, Map<String, String>) -> T): T {
        var retried = false
        var refreshed = false
        while (true) {
            val session = sessions.get()
            val server = session?.servers?.firstOrNull { it.id == serverId }
                ?: throw PlexException(PlexException.Kind.UNAUTHORIZED, "Not signed in to this Plex server")
            var base: String? = null
            try {
                base = baseUrl(session.clientId, server)
                return block(base, headers(session.clientId, server.token))
            } catch (e: PlexException) {
                when (e.kind) {
                    PlexException.Kind.INTERRUPTED -> {
                        if (retried) throw e
                        retried = true
                        base?.let { baseUrls.remove(serverId, it) }
                    }
                    PlexException.Kind.UNREACHABLE, PlexException.Kind.UNAUTHORIZED -> {
                        if (refreshed || !refreshAfter(e)) throw e
                        refreshed = true
                    }
                    else -> throw e
                }
            }
        }
    }

    /** False when the list was re-read moments ago or plex.tv does not answer either. */
    private suspend fun refreshAfter(cause: PlexException): Boolean {
        if (nowMs() - refreshedAt < REFRESH_INTERVAL_MS) return false
        return try {
            refreshServers()
            true
        } catch (e: IOException) {
            Timber.w("Plex server list not refreshed after %s", cause.kind)
            false
        }
    }

    /** The first address that answers: local ones first, then remote, then Plex's relay. */
    private suspend fun baseUrl(clientId: String, server: PlexServer): String {
        baseUrls[server.id]?.let { return it }
        return resolveLock.withLock {
            baseUrls[server.id]?.let { return@withLock it }
            val https = server.connections.filter { it.uri.startsWith("https://") }
            if (https.isEmpty()) {
                throw PlexException(PlexException.Kind.NO_SECURE_CONNECTION, "The Plex server offers no secure (HTTPS) address")
            }
            val failedAt = unreachableAt[server.id]
            if (failedAt == null || nowMs() - failedAt > UNREACHABLE_MEMORY_MS) {
                val tiers = listOf(
                    https.filter { it.local && !it.relay },
                    https.filter { !it.local && !it.relay },
                    https.filter { it.relay },
                )
                for (tier in tiers) {
                    val found = firstAnswering(clientId, tier) ?: continue
                    baseUrls[server.id] = found
                    unreachableAt.remove(server.id)
                    return@withLock found
                }
                unreachableAt[server.id] = nowMs()
            }
            throw PlexException(PlexException.Kind.UNREACHABLE, "The Plex server does not answer")
        }
    }

    /** Asked in parallel: a PC lists every virtual adapter, and each dead address costs a timeout. */
    private suspend fun firstAnswering(clientId: String, connections: List<PlexConnection>): String? = coroutineScope {
        connections.map { connection ->
            val base = connection.uri.trimEnd('/')
            async {
                try {
                    // No token: this address has not proven anything yet.
                    send(PlexRequest("$base/identity", headers(clientId, null), connectTimeoutMs = PROBE_TIMEOUT_MS)) { _, _, _ -> base }
                } catch (e: IOException) {
                    null
                }
            }
        }.awaitAll().firstOrNull { it != null }
    }

    private fun resetConnections() {
        baseUrls.clear()
        unreachableAt.clear()
    }

    private fun headers(clientId: String, token: String?): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("User-Agent", userAgent)
        put("X-Plex-Client-Identifier", clientId)
        put("X-Plex-Product", PRODUCT)
        put("X-Plex-Platform", "Android")
        put("X-Plex-Device-Name", PRODUCT)
        if (token != null) put("X-Plex-Token", token)
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T> json(request: PlexRequest, type: DeserializationStrategy<T>): T =
        send(request) { _, _, body ->
            try {
                PlexJson.decodeFromStream(type, body)
            } catch (e: SerializationException) {
                throw PlexException(PlexException.Kind.SERVER_ERROR, "Unexpected answer from Plex", e)
            }
        }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> send(request: PlexRequest, read: (Int, (String) -> String?, InputStream) -> T): T =
        withContext(Dispatchers.IO) {
            try {
                http.exchange(request) { status, header, body ->
                    when (status) {
                        in 200..299 -> read(status, header, body)
                        401, 403 -> throw PlexException(PlexException.Kind.UNAUTHORIZED, "Plex refused the sign-in (HTTP $status)")
                        404, 410, 416 -> throw PlexException(PlexException.Kind.NOT_FOUND, "Not found on Plex (HTTP $status)")
                        else -> throw PlexException(PlexException.Kind.SERVER_ERROR, "Plex answered HTTP $status")
                    }
                } as T
            } catch (e: CancellationException) {
                throw e
            } catch (e: PlexException) {
                throw e
            } catch (e: IOException) {
                throw PlexException(PlexException.Kind.INTERRUPTED, "Plex connection failed", e)
            }
        }

    companion object {
        const val PRODUCT = "TrackForge"
        private const val PLEX_TV = "https://plex.tv/api/v2"
        private const val TYPE_TRACK = 10
        private const val PAGE_SIZE = 1_000
        private const val PARALLEL_PAGES = 3
        private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
        private const val PROBE_TIMEOUT_MS = 3_000
        private const val UNREACHABLE_MEMORY_MS = 5_000L
        private const val REFRESH_INTERVAL_MS = 30_000L

        private fun readExactly(body: InputStream, length: Int): ByteArray {
            val out = ByteArray(length)
            var got = 0
            while (got < length) {
                val n = body.read(out, got, length - got)
                if (n < 0) throw IOException("Range ended after $got of $length bytes")
                got += n
            }
            return out
        }
    }
}
