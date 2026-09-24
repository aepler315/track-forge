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
 * Abstraction over enumerating a document tree (§5). Kept separate from the SAF implementation
 * so scan/matching logic can be exercised with a fake tree in unit tests, without SAF or Robolectric.
 */
interface FileTreeSource {
    /** Immediate children of [treeUri] (a root's tree URI, or a child directory's document URI). */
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
        val listed = listChildren(parent).firstOrNull {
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
        val listed = listChildren(parent).firstOrNull {
            !it.isDirectory && it.name.equals(name, ignoreCase = true)
        }
        val uri = listed?.docUri ?: if (parent.isEmpty()) name else "$parent/$name"
        return writeBytes(uri, bytes)
    }
}
