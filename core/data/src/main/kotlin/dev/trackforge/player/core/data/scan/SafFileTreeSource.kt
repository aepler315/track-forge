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
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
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
}
