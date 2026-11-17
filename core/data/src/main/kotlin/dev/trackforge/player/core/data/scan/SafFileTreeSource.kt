package dev.trackforge.player.core.data.scan

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SAF-backed [FileTreeSource]. Uses a single batch [DocumentsContract] child-documents query per
 * directory (§5: "never DocumentFile.listFiles, which is per-file IPC").
 */
@Singleton
class SafFileTreeSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : FileTreeSource {

    override suspend fun listChildren(treeUri: String): List<FileTreeEntry> {
        try {
            return queryChildren(treeUri)
        } catch (e: TreeQueryException) {
            throw e
        } catch (e: SecurityException) {
            // A revoked persisted grant surfaces as a SecurityException from the provider.
            throw TreeQueryException(TreeQueryException.Kind.PERMISSION_LOST, "No access to $treeUri", e)
        } catch (e: Exception) {
            // IllegalArgumentException (unknown document / unmounted volume), provider
            // crashes, IllegalStateException from a dead cursor window — never "empty" (R5-02).
            throw TreeQueryException(TreeQueryException.Kind.UNAVAILABLE, "Tree query failed for $treeUri", e)
        }
    }

    private fun queryChildren(treeUri: String): List<FileTreeEntry> {
        val parsedTreeUri = Uri.parse(treeUri)
        // The bare tree URI ACTION_OPEN_DOCUMENT_TREE returns (root.treeUri, on the very first
        // call) has no "/document/" segment — getDocumentId throws on it. Child URIs this class
        // itself builds below (via buildDocumentUriUsingTree) are proper document URIs. Distinguish
        // the two rather than assuming every call site already holds a document URI.
        val documentId = if (DocumentsContract.isDocumentUri(context, parsedTreeUri)) {
            DocumentsContract.getDocumentId(parsedTreeUri)
        } else {
            DocumentsContract.getTreeDocumentId(parsedTreeUri)
        }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parsedTreeUri, documentId)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        val entries = mutableListOf<FileTreeEntry>()
        val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
            ?: throw TreeQueryException(
                TreeQueryException.Kind.UNAVAILABLE,
                "Null cursor for $childrenUri",
            )
        cursor.use {
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            val mtimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            while (cursor.moveToNext()) {
                val childDocumentId = cursor.getString(idIndex)
                entries += FileTreeEntry(
                    name = cursor.getString(nameIndex) ?: childDocumentId,
                    docUri = DocumentsContract.buildDocumentUriUsingTree(parsedTreeUri, childDocumentId).toString(),
                    isDirectory = cursor.getString(mimeIndex) == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = cursor.getLong(sizeIndex),
                    mtime = cursor.getLong(mtimeIndex),
                )
            }
        }
        return entries
    }

    override suspend fun readBytes(docUri: String): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(docUri))?.use { it.readBytes() }
        }.getOrNull()
    }

    override suspend fun writeBytes(docUri: String, bytes: ByteArray): Boolean {
        return runCatching {
            context.contentResolver.openOutputStream(Uri.parse(docUri))?.use { it.write(bytes) } != null
        }.getOrDefault(false)
    }

    override suspend fun delete(docUri: String): Boolean {
        return runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(docUri))
        }.getOrDefault(false)
    }

    override suspend fun readSibling(docUri: String, name: String): ByteArray? {
        val parent = parentDocumentUri(docUri) ?: return null
        val listed = runCatching { listChildren(parent.toString()) }.getOrElse { return null }.firstOrNull {
            !it.isDirectory && it.name.equals(name, ignoreCase = true)
        } ?: return null
        return readBytes(listed.docUri)
    }

    override suspend fun writeSibling(docUri: String, name: String, bytes: ByteArray): Boolean {
        return runCatching {
            val parent = parentDocumentUri(docUri) ?: return false
            val existing = listChildren(parent.toString()).firstOrNull {
                !it.isDirectory && it.name.equals(name, ignoreCase = true)
            }
            val target = existing?.docUri?.let { Uri.parse(it) }
                ?: DocumentsContract.createDocument(
                    context.contentResolver,
                    parent,
                    "text/plain",
                    name,
                )
                ?: return false
            context.contentResolver.openOutputStream(target, "wt")?.use { it.write(bytes) } != null
        }.getOrDefault(false)
    }

    /** Parent folder of a tree-document URI, or null when the id has no `/` segment. */
    private fun parentDocumentUri(docUri: String): Uri? {
        val uri = Uri.parse(docUri)
        if (!DocumentsContract.isDocumentUri(context, uri)) return null
        val docId = DocumentsContract.getDocumentId(uri)
        val parentId = docId.substringBeforeLast('/', missingDelimiterValue = "")
        if (parentId.isEmpty() || parentId == docId) return null
        return DocumentsContract.buildDocumentUriUsingTree(uri, parentId)
    }
}
