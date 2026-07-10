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
}
