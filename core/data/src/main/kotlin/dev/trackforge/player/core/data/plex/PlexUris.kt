package dev.trackforge.player.core.data.plex

import java.net.URLDecoder
import java.net.URLEncoder

/** A folder or file of one Plex library, addressed by its path on the server's own disk. */
data class PlexRef(
    val serverId: String,
    val sectionId: String,
    /** Normalised by [PlexUris.normalizePath]: `/`-separated, no trailing `/`. */
    val path: String,
    /** The bare tree URI of a music root, as opposed to a document below it. */
    val isTree: Boolean,
)

/**
 * URIs of Plex files (BN-460). They have the shape of SAF tree/document URIs, so `roots.rootKey`,
 * `docUri` columns and every `ContentResolver.openFileDescriptor` call site work unchanged; the
 * app's own [PlexFileProvider] answers them.
 *
 * `content://<applicationId>.plexmusic/tree/<docId>[/document/<docId>]`, where a docId is
 * `<server id>.<library id>:<path on the server>`. No token and no server address is in a URI:
 * those change, and a docUri is stored in the database.
 */
object PlexUris {
    const val AUTHORITY_SUFFIX = ".plexmusic"

    fun authority(applicationId: String): String = applicationId + AUTHORITY_SUFFIX

    fun isPlex(uri: String): Boolean =
        uri.startsWith(SCHEME) && uri.removePrefix(SCHEME).substringBefore('/').endsWith(AUTHORITY_SUFFIX)

    fun treeUri(authority: String, serverId: String, sectionId: String, path: String): String =
        "$SCHEME$authority/tree/${encode(docId(serverId, sectionId, normalizePath(path)))}"

    /** Document [path] in the same tree as [uri] (a tree URI or any document URI of that tree). */
    fun documentUri(uri: String, path: String): String {
        val ref = requireNotNull(parse(uri)) { "not a Plex URI" }
        return "${uri.substringBefore("/document/")}/document/${encode(docId(ref.serverId, ref.sectionId, path))}"
    }

    /** Null when [uri] is not a Plex URI. A `#cue=N` fragment is ignored. */
    fun parse(uri: String): PlexRef? {
        if (!isPlex(uri)) return null
        val clean = uri.substringBefore('#').substringBefore('?')
        val isTree = "/document/" !in clean
        val encoded = clean.substringAfter(if (isTree) "/tree/" else "/document/", "")
        val docId = runCatching { URLDecoder.decode(encoded, UTF_8) }.getOrNull() ?: return null
        val colon = docId.indexOf(':')
        if (colon <= 0) return null
        val owner = docId.substring(0, colon)
        val serverId = owner.substringBeforeLast('.', "")
        val sectionId = owner.substringAfterLast('.')
        if (serverId.isEmpty() || sectionId.isEmpty()) return null
        return PlexRef(serverId, sectionId, docId.substring(colon + 1), isTree)
    }

    /** A Windows path (`D:\Music`, `\\nas\music`) becomes `/`-separated; others only lose a trailing `/`. */
    fun normalizePath(path: String): String {
        val windows = WINDOWS_DRIVE.containsMatchIn(path) || path.startsWith("\\\\")
        return (if (windows) path.replace('\\', '/') else path).trimEnd('/')
    }

    private fun docId(serverId: String, sectionId: String, path: String) = "$serverId.$sectionId:$path"

    private fun encode(value: String): String = URLEncoder.encode(value, UTF_8).replace("+", "%20")

    private const val SCHEME = "content://"
    private const val UTF_8 = "UTF-8"
    private val WINDOWS_DRIVE = Regex("^[A-Za-z]:\\\\")
}
