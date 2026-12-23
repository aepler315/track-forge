package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.Root
import java.net.URI
import java.net.URLDecoder

/**
 * §5 / §19.1 watch-for-changes: which roots to observe, and whether a tree URI is a
 * primary-external path (FileObserver / inotify) or needs a MediaStore ContentObserver.
 */
object WatchPolicy {
    const val DEBOUNCE_MS = 1_500L

    enum class Kind { FILE_TREE, MEDIASTORE }

    fun isGlobalWatchEnabled(raw: String): Boolean = raw != "false"

    /** A Plex folder has no change events on this device (BN-460); a rescan picks changes up. */
    fun shouldWatch(globalEnabled: Boolean, root: Root): Boolean =
        globalEnabled && root.enabled && root.watch && !PlexUris.isPlex(root.treeUri)

    fun watchableRoots(roots: List<Root>, globalEnabled: Boolean): List<Root> =
        roots.filter { shouldWatch(globalEnabled, it) }

    fun observerKind(treeUri: String, primaryStoragePath: String): Kind =
        if (resolvePrimaryPath(treeUri, primaryStoragePath) != null) Kind.FILE_TREE else Kind.MEDIASTORE

    /**
     * Maps a SAF tree / file URI onto a real path under [primaryStoragePath], or null
     * when the tree is not on primary external storage (SD card, MediaStore, opaque SAF).
     */
    fun resolvePrimaryPath(treeUri: String, primaryStoragePath: String): String? {
        if (treeUri.isBlank()) return null
        val primary = primaryStoragePath.trimEnd('/')
        if (primary.isEmpty()) return null
        if (treeUri.startsWith("/") && !treeUri.startsWith("//")) {
            return pathIfPrimary(treeUri, primary)
        }
        val uri = try {
            URI(treeUri)
        } catch (_: Exception) {
            return null
        }
        return when (uri.scheme?.lowercase()) {
            "file", null -> pathIfPrimary(uri.path ?: return null, primary)
            "content" -> resolveSafPrimary(uri, primary)
            else -> null
        }
    }

    private fun resolveSafPrimary(uri: URI, primary: String): String? {
        if (uri.host != "com.android.externalstorage.documents") return null
        val encodedId = (uri.rawPath ?: uri.path ?: return null)
            .substringAfter("/tree/", missingDelimiterValue = "")
            .substringBefore('/')
        if (encodedId.isEmpty()) return null
        val docId = percentDecode(encodedId)
        val colon = docId.indexOf(':')
        if (colon < 0) return null
        if (!docId.substring(0, colon).equals("primary", ignoreCase = true)) return null
        val rel = docId.substring(colon + 1).trimStart('/')
        return if (rel.isEmpty()) primary else "$primary/$rel"
    }

    private fun pathIfPrimary(path: String, primary: String): String? {
        val normalized = path.trimEnd('/')
        if (normalized.isEmpty()) return null
        return if (normalized == primary || normalized.startsWith("$primary/")) normalized else null
    }

    /** Percent-decode without treating `+` as space (SAF document ids use `%20`). */
    private fun percentDecode(raw: String): String =
        URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name())
}
