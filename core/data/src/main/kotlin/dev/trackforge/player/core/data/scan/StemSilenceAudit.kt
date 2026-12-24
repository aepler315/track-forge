package dev.trackforge.player.core.data.scan

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.common.SilenceMeasure
import dev.trackforge.player.core.common.StemSilenceEstimator
import dev.trackforge.player.core.data.playback.SilenceScanner
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.StemSilenceEntry
import dev.trackforge.player.core.model.StemSilenceLog
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Scans stem audio for lead/trail silence and writes a portable audit log into
 * each STEMS root at `.trackforge/stem-silence.json` (+ optional .md summary).
 * An existing log is merged, not overwritten ([StemSilenceLogMerger]).
 */
@Singleton
class StemSilenceAudit @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rootDao: RootDao,
    private val stemSetDao: StemSetDao,
    private val stemDao: StemDao,
    private val silenceScanner: SilenceScanner,
    private val settings: SettingsRepository,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    data class ScanResult(
        val rootsScanned: Int,
        val entries: Int,
        val totalEstimatedSavingsBytes: Long,
        val logsWritten: Int,
    )

    /**
     * Full audit of all enabled STEMS roots. Uses settings:
     * - `library.stemSilenceThresholdDb` (default −50)
     * - `library.stemSilenceMaxTrimSec` (default 60)
     */
    suspend fun scanAllAndWriteLogs(): ScanResult = withContext(Dispatchers.IO) {
        val thresholdDb = settings.observeValue(KEY_THRESHOLD_DB).first().toFloatOrNull() ?: -50f
        val maxTrimSec = settings.observeValue(KEY_MAX_TRIM_SEC).first().toIntOrNull() ?: 60
        val maxTrimMs = maxTrimSec.coerceIn(1, 300) * 1000L

        val roots = rootDao.observeAll().first()
            // The audit writes its log into the root, and Plex folders are read-only (BN-460).
            .filter { it.type == RootType.STEMS && it.enabled && !PlexUris.isPlex(it.treeUri) }
        var totalEntries = 0
        var totalSavings = 0L
        var written = 0

        // All stem sets are under some stems root; we rewrite the same log into each root
        // (sets without a matching tree URI still appear in every root log is wasteful).
        // Prefer one combined log per root filtered by dirDocUri tree membership.
        val allSets = stemSetDao.getAll().filterNot { PlexUris.isPlex(it.dirDocUri) }
        val allStems = stemDao.getAll()
        val bySet = allStems.groupBy { it.stemSetId }

        for (root in roots) {
            val treeId = runCatching {
                DocumentsContract.getTreeDocumentId(Uri.parse(root.treeUri))
            }.getOrNull().orEmpty()
            val sets = allSets.filter { set ->
                set.dirDocUri.startsWith(root.treeUri) ||
                    (treeId.isNotEmpty() && set.dirDocUri.contains(treeId))
            }.ifEmpty {
                // Fallback: single stems root → audit every known stem set.
                if (roots.size == 1) allSets else emptyList()
            }
            val entries = mutableListOf<StemSilenceEntry>()
            val auditedRelPaths = mutableSetOf<String>()

            for (set in sets) {
                val stems = bySet[set.id].orEmpty()
                for (stem in stems) {
                    val relPath = set.dirRelPath.trimEnd('/') + "/" +
                        stem.docUri.substringAfterLast('/').substringBefore('#')
                    auditedRelPaths += relPath
                    val durationMs = stem.durationMs ?: 0L
                    val measure = if (durationMs > 0L && stem.docUri.isNotBlank()) {
                        try {
                            silenceScanner.measure(
                                uri = stem.docUri.substringBefore('#'),
                                regionStartMs = 0L,
                                regionEndMs = durationMs,
                                thresholdDb = thresholdDb,
                                maxTrimMs = maxTrimMs,
                            )
                        } catch (t: Throwable) {
                            Timber.w(t, "Stem silence measure failed %s", stem.docUri)
                            SilenceMeasure()
                        }
                    } else {
                        SilenceMeasure()
                    }
                    // Resolve file size via ContentResolver when possible.
                    val size = querySize(stem.docUri)
                    val active = StemSilenceEstimator.activeMs(
                        durationMs, measure.leadMs, measure.trailMs,
                    )
                    val savings = StemSilenceEstimator.estimatedSavingsBytes(
                        fileSizeBytes = size,
                        durationMs = durationMs,
                        leadMs = measure.leadMs,
                        trailMs = measure.trailMs,
                    )
                    if (measure.leadMs <= 0L && measure.trailMs <= 0L) continue
                    entries += StemSilenceEntry(
                        relPath = relPath,
                        docUri = stem.docUri,
                        fileSizeBytes = size,
                        durationMs = durationMs,
                        leadSilenceMs = measure.leadMs,
                        trailSilenceMs = measure.trailMs,
                        activeMs = active,
                        estimatedSavingsBytes = savings,
                        status = if (savings > 0) {
                            StemSilenceLogMerger.STATUS_CANDIDATE
                        } else {
                            StemSilenceLogMerger.STATUS_IGNORED
                        },
                    )
                }
            }

            val fresh = StemSilenceLog(
                thresholdDb = thresholdDb,
                maxTrimMsPerEnd = maxTrimMs,
                updatedAtEpochMs = System.currentTimeMillis(),
                entries = entries.sortedByDescending { it.estimatedSavingsBytes },
            )
            val log = StemSilenceLogMerger.merge(readLog(root.treeUri), fresh, auditedRelPaths)
            if (writeLog(root.treeUri, log)) {
                written++
            }
            totalEntries += log.entries.size
            totalSavings += log.totalEstimatedSavingsBytes
        }

        ScanResult(
            rootsScanned = roots.size,
            entries = totalEntries,
            totalEstimatedSavingsBytes = totalSavings,
            logsWritten = written,
        )
    }

    private fun querySize(docUri: String): Long {
        if (docUri.isBlank()) return 0L
        return runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(docUri), "r")?.use {
                it.statSize.coerceAtLeast(0L)
            } ?: 0L
        }.getOrDefault(0L)
    }

    /** Existing log under the root, or null when absent/unreadable (a corrupt log is replaced). */
    private fun readLog(treeUri: String): StemSilenceLog? = try {
        val tree = Uri.parse(treeUri)
        findRelative(tree, StemSilenceLog.REL_PATH_JSON)?.let { uri ->
            context.contentResolver.openInputStream(uri)?.use { input ->
                json.decodeFromString(StemSilenceLog.serializer(), input.readBytes().toString(Charsets.UTF_8))
            }
        }
    } catch (t: Throwable) {
        Timber.w(t, "Unreadable stem silence log under %s; it will be replaced", treeUri)
        null
    }

    private fun findRelative(treeUri: Uri, relativePath: String): Uri? {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null
        var docId = if (DocumentsContract.isDocumentUri(context, treeUri)) {
            DocumentsContract.getDocumentId(treeUri)
        } else {
            DocumentsContract.getTreeDocumentId(treeUri)
        }
        for (name in segments) {
            docId = findChild(treeUri, docId, name) ?: return null
        }
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    }

    private fun writeLog(treeUri: String, log: StemSilenceLog): Boolean {
        return try {
            val tree = Uri.parse(treeUri)
            val jsonBody = json.encodeToString(StemSilenceLog.serializer(), log)
            val mdBody = StemSilenceEstimator.toMarkdown(
                thresholdDb = log.thresholdDb,
                maxTrimMs = log.maxTrimMsPerEnd,
                updatedAtEpochMs = log.updatedAtEpochMs,
                totalSavingsBytes = log.totalEstimatedSavingsBytes,
                entryLines = log.entries.take(200).map { e ->
                    "| `${e.relPath}` | ${e.leadSilenceMs} | ${e.trailSilenceMs} | " +
                        "${e.activeMs} | ${StemSilenceEstimator.formatBytes(e.estimatedSavingsBytes)} |"
                },
            )
            writeRelative(tree, StemSilenceLog.REL_PATH_JSON, jsonBody, "application/json")
            writeRelative(tree, StemSilenceLog.REL_PATH_MD, mdBody, "text/markdown")
            true
        } catch (t: Throwable) {
            Timber.e(t, "Failed to write stem silence log under %s", treeUri)
            false
        }
    }

    /**
     * Create/overwrite [relativePath] (may include directories like `.trackforge/…`)
     * under a document tree URI.
     */
    private fun writeRelative(
        treeUri: Uri,
        relativePath: String,
        content: String,
        mime: String,
    ) {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return
        var parentDocId = if (DocumentsContract.isDocumentUri(context, treeUri)) {
            DocumentsContract.getDocumentId(treeUri)
        } else {
            DocumentsContract.getTreeDocumentId(treeUri)
        }
        // Ensure intermediate directories exist.
        for (i in 0 until segments.lastIndex) {
            val name = segments[i]
            parentDocId = findOrCreateChild(treeUri, parentDocId, name, isDir = true)
                ?: return
        }
        val fileName = segments.last()
        val fileDocId = findOrCreateChild(treeUri, parentDocId, fileName, isDir = false, mime = mime)
            ?: return
        val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, fileDocId)
        context.contentResolver.openOutputStream(fileUri, "wt")?.use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
        }
    }

    private fun findOrCreateChild(
        treeUri: Uri,
        parentDocId: String,
        displayName: String,
        isDir: Boolean,
        mime: String = "application/octet-stream",
    ): String? {
        findChild(treeUri, parentDocId, displayName)?.let { return it }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            if (isDir) DocumentsContract.Document.MIME_TYPE_DIR else mime,
            displayName,
        ) ?: return null
        return DocumentsContract.getDocumentId(created)
    }

    private fun findChild(treeUri: Uri, parentDocId: String, displayName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                if (displayName.equals(cursor.getString(nameIdx), ignoreCase = true)) {
                    return cursor.getString(idIdx)
                }
            }
        }
        return null
    }

    companion object {
        const val KEY_THRESHOLD_DB = "library.stemSilenceThresholdDb"
        const val KEY_MAX_TRIM_SEC = "library.stemSilenceMaxTrimSec"
    }
}
