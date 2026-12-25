package dev.trackforge.player.core.data.scan

/** One child returned by [FileTreeSource.listChildren]. */
data class FileTreeEntry(
    val name: String,
    val docUri: String,
    val isDirectory: Boolean,
    val size: Long,
    val mtime: Long,
)

/**
 * §5 [R5-02] a tree query that could not be answered: a null cursor or a provider exception.
 * It MUST NOT be read as an empty folder — the scanner skips the root instead of marking its
 * files missing. [kind] says whether the grant is gone or the provider/volume is unavailable.
 */
class TreeQueryException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : java.io.IOException(message, cause) {
    enum class Kind { PERMISSION_LOST, UNAVAILABLE }
}

/**
 * Abstraction over enumerating a document tree (§5). Kept separate from the SAF implementation
 * so scan/matching logic can be exercised with a fake tree in unit tests, without SAF or Robolectric.
 */
interface FileTreeSource {
    /** A scan starts: listings a remote source remembered from an earlier one are out of date (BN-468). */
    suspend fun beginScan() = Unit

    /**
     * Immediate children of [treeUri] (a root's tree URI, or a child directory's document URI).
     * Throws [TreeQueryException] when the query fails (null cursor, revoked grant, provider
     * error); an empty list always means a genuinely empty folder (§5 R5-02).
     */
    suspend fun listChildren(treeUri: String): List<FileTreeEntry>

    /** Read a document's full bytes (cue sidecars, small tags). Null if unreadable. */
    suspend fun readBytes(docUri: String): ByteArray? = null

    /** Write bytes to an existing document. Default false (read-only / tests). */
    suspend fun writeBytes(docUri: String, bytes: ByteArray): Boolean = false

    /** Permanently delete a document (SAF). Default false (read-only / tests). */
    suspend fun delete(docUri: String): Boolean = false

    /**
     * Read a sibling of [docUri] named [name] (e.g. `Song.lrc` next to `Song.flac`).
     * Default uses [listChildren] on the string parent, which Fake trees understand.
     */
    suspend fun readSibling(docUri: String, name: String): ByteArray? {
        val parent = docUri.substringBeforeLast('/', missingDelimiterValue = "")
        val listed = runCatching { listChildren(parent) }.getOrElse { return null }.firstOrNull {
            !it.isDirectory && it.name.equals(name, ignoreCase = true)
        }
        val uri = listed?.docUri ?: if (parent.isEmpty()) name else "$parent/$name"
        return readBytes(uri)
    }

    /**
     * Create or overwrite a sibling of [docUri] named [name]. Default writes via [writeBytes]
     * using the string parent (Fake trees). Production SAF overrides this to createDocument.
     */
    suspend fun writeSibling(docUri: String, name: String, bytes: ByteArray): Boolean {
        val parent = docUri.substringBeforeLast('/', missingDelimiterValue = "")
        val listed = runCatching { listChildren(parent) }.getOrElse { return false }.firstOrNull {
            !it.isDirectory && it.name.equals(name, ignoreCase = true)
        }
        val uri = listed?.docUri ?: if (parent.isEmpty()) name else "$parent/$name"
        return writeBytes(uri, bytes)
    }
}
