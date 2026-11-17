package dev.trackforge.player.core.model

import java.net.URLDecoder

/**
 * Plan v1.1 §4 `roots.rootKey` / `volumeUuid` derivation from a SAF tree URI
 * (`content://<authority>/tree/<encoded tree documentId>[/document/...]`).
 *
 * A tree document ID is "path-shaped" when it comes from the external-storage provider, whose
 * IDs have the form `<volume>:<path>` (e.g. `primary:Music/Rock`, `1234-ABCD:`). Its key is
 * `<volume>:<path>`, so re-picking the same directory yields the same key. Any other tree
 * (cloud providers, opaque IDs) keys as `<authority>:<documentId>`.
 *
 * Pure Kotlin (no android.net.Uri) so it runs inside Room migrations and on the JVM test
 * classpath.
 */
object RootKeys {

    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    data class Identity(val rootKey: String, val volumeUuid: String?)

    /** Null when [treeUri] is not a parseable SAF tree URI. */
    fun derive(treeUri: String): Identity? {
        val withoutScheme = treeUri.substringAfter("content://", missingDelimiterValue = "")
        if (withoutScheme.isEmpty()) return null
        val authority = withoutScheme.substringBefore('/')
        val encodedDocId = withoutScheme.substringAfter("/tree/", missingDelimiterValue = "")
            .substringBefore('/')
        if (authority.isEmpty() || encodedDocId.isEmpty()) return null
        val docId = decode(encodedDocId)
        val colon = docId.indexOf(':')
        if (authority == EXTERNAL_STORAGE_AUTHORITY && colon > 0) {
            val volume = docId.substring(0, colon)
            val path = docId.substring(colon + 1).trim('/')
            return Identity(rootKey = "$volume:$path", volumeUuid = volume)
        }
        return Identity(rootKey = "$authority:$docId", volumeUuid = null)
    }

    /**
     * Root-relative path of [docUri] (a `buildDocumentUriUsingTree(treeUri, docId)` URI) under
     * [treeUri], when both IDs are path-shaped (`<volume>:<path>`). `""` = the tree itself.
     * Null when [docUri] is not under [treeUri] or the provider's IDs are opaque. The result is
     * not NFC-normalized; callers normalize.
     */
    fun relPathUnderTree(treeUri: String, docUri: String): String? {
        val prefix = "${treeUri.trimEnd('/')}/document/"
        if (!docUri.startsWith(prefix)) return null
        val treeDocId = decode(
            treeUri.substringAfter("/tree/", missingDelimiterValue = "").substringBefore('/'),
        )
        val docId = decode(docUri.removePrefix(prefix).substringBefore('#').substringBefore('/'))
        if (treeDocId.isEmpty() || !treeDocId.contains(':') || !docId.contains(':')) return null
        val base = treeDocId.trimEnd('/')
        return when {
            docId == base -> ""
            // A volume-root tree (`primary:`) has children `primary:Music/...` with no separator.
            base.endsWith(':') && docId.startsWith(base) -> docId.removePrefix(base).trim('/')
            docId.startsWith("$base/") -> docId.removePrefix("$base/")
            else -> null
        }
    }

    private fun decode(value: String): String = runCatching {
        // '+' is a literal in SAF URIs, not an encoded space.
        URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8.name())
    }.getOrDefault(value)
}
