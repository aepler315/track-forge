package dev.trackforge.player.core.data.plex

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException

internal val PlexJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/** What sign-in stores, as one `secret` value (it holds tokens). [toString] hides them. */
@Serializable
data class PlexSession(
    val clientId: String,
    val accountToken: String,
    val servers: List<PlexServer> = emptyList(),
) {
    override fun toString(): String = "PlexSession(servers=${servers.size})"
}

@Serializable
data class PlexServer(
    val id: String,
    val name: String,
    val token: String,
    val connections: List<PlexConnection> = emptyList(),
) {
    override fun toString(): String = "PlexServer($name)"
}

@Serializable
data class PlexConnection(val uri: String, val local: Boolean = false, val relay: Boolean = false)

/** A sign-in waiting for the user to approve it at [approveUrl]. */
data class PlexPin(val id: Long, val code: String, val clientId: String, val expiresInSec: Int) {
    val approveUrl: String
        get() = "https://app.plex.tv/auth#?clientID=$clientId&code=$code&context%5Bdevice%5D%5Bproduct%5D=${PlexClient.PRODUCT}"
}

/** One music library of a server with the folders it is made of (paths on the server). */
data class PlexMusicLibrary(val sectionId: String, val title: String, val folders: List<String>)

/** One audio file of a music library, with Plex's own metadata as the tag-read fallback. */
@Serializable
data class PlexPart(
    @SerialName("p") val path: String,
    @SerialName("k") val key: String,
    @SerialName("s") val size: Long,
    @SerialName("d") val durationMs: Long = 0,
    @SerialName("t") val title: String? = null,
    @SerialName("a") val artist: String? = null,
    @SerialName("l") val album: String? = null,
    @SerialName("n") val trackNo: Int? = null,
    @SerialName("c") val discNo: Int? = null,
    /** Cover image path on the server: the track's own, else the album's. */
    @SerialName("i") val thumb: String? = null,
    @SerialName("g") val albumArtist: String? = null,
) {
    /** The part key's change stamp (epoch seconds); it moves when the file does. 0 when absent. */
    val mtime: Long
        get() = CHANGE_STAMP.find(key)?.groupValues?.get(1)?.toLongOrNull()?.times(1_000) ?: 0L
}

private val CHANGE_STAMP = Regex("^/library/parts/\\d+/(\\d+)/")

class PlexException(val kind: Kind, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Kind {
        /** Signed out, token revoked, or no permission on the server. */
        UNAUTHORIZED,

        /** A request to a server that did answer before was cut off or timed out. */
        INTERRUPTED,

        /** No address of the server answers. */
        UNREACHABLE,

        /** The server offers no HTTPS address ([R15-08]: the app never uses cleartext). */
        NO_SECURE_CONNECTION,
        NOT_FOUND,
        SERVER_ERROR,
    }
}

// Wire shapes (only the fields used).

@Serializable
internal data class WirePin(val id: Long, val code: String = "", val authToken: String? = null, val expiresIn: Int = 900)

@Serializable
internal data class WireResource(
    val name: String = "",
    val clientIdentifier: String = "",
    val provides: String = "",
    val accessToken: String? = null,
    val connections: List<PlexConnection> = emptyList(),
)

@Serializable
internal data class WireEnvelope(@SerialName("MediaContainer") val container: WireContainer = WireContainer())

@Serializable
internal data class WireContainer(
    val size: Int = 0,
    val totalSize: Int? = null,
    @SerialName("Directory") val directories: List<WireDirectory> = emptyList(),
    @SerialName("Metadata") val metadata: List<WireTrack> = emptyList(),
)

@Serializable
internal data class WireDirectory(
    val key: String = "",
    val type: String = "",
    val title: String = "",
    @SerialName("Location") val locations: List<WireLocation> = emptyList(),
)

@Serializable
internal data class WireLocation(val path: String = "")

@Serializable
internal data class WireTrack(
    val title: String? = null,
    val grandparentTitle: String? = null,
    val originalTitle: String? = null,
    val parentTitle: String? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val duration: Long = 0,
    val thumb: String? = null,
    val parentThumb: String? = null,
    @SerialName("Media") val media: List<WireMedia> = emptyList(),
)

@Serializable
internal data class WireMedia(@SerialName("Part") val parts: List<WirePart> = emptyList())

@Serializable
internal data class WirePart(val key: String = "", val file: String = "", val size: Long = 0, val duration: Long = 0)
