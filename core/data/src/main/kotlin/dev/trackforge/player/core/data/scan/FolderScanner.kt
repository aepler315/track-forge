package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.database.DefaultStemRegistry
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.flow.first
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

private val AUDIO_EXTENSIONS = setOf(
    "flac", "m4a", "alac", "wav", "wave", "aiff", "aif",
    "mp3", "aac", "ogg", "oga", "opus", "wv", "ape",
    "dsf", "dff",
)

private fun isAudioFile(path: String): Boolean =
    path.substringAfterLast('.', missingDelimiterValue = "").lowercase() in AUDIO_EXTENSIONS

private data class TreeNode(
    val relPath: String,
    val docUri: String,
    val isDirectory: Boolean,
    val size: Long,
    val mtime: Long,
)

private suspend fun FileTreeSource.walk(treeUri: String): List<TreeNode> {
    val result = mutableListOf<TreeNode>()

    suspend fun visit(uri: String, relPath: String) {
        for (child in listChildren(uri)) {
            val childRelPath = if (relPath.isEmpty()) child.name else "$relPath/${child.name}"
            result += TreeNode(childRelPath, child.docUri, child.isDirectory, child.size, child.mtime)
            if (child.isDirectory) {
                visit(child.docUri, childRelPath)
            }
        }
    }

    visit(treeUri, "")
    return result
}

/**
 * §5 scan pipeline, M1 slice: enumerate each root → tag extraction → §6 variant/stem matching →
 * persist. Quick-scan diffing, cue resolution, and FTS indexing are separate later milestones;
 * this always does a full walk + upsert (existing rows are matched and updated by docUri/songId,
 * not blindly duplicated). Runs off the main thread — [ScanWorker] supplies the dispatcher.
 */
@Singleton
class FolderScanner @Inject constructor(
    private val fileTreeSource: FileTreeSource,
    private val tagExtractor: TagExtractor,
    private val rootDao: RootDao,
    private val folderDao: FolderDao,
    private val songDao: SongDao,
    private val variantDao: VariantDao,
    private val stemSetDao: StemSetDao,
    private val stemDao: StemDao,
    private val stemRegistryDao: StemRegistryDao,
) {

    suspend fun scanAll() {
        val roots = rootDao.getAllEnabled()
        // The Room onCreate callback seeds the registry fire-and-forget (DatabaseModule); a scan
        // that races ahead of it would otherwise see an empty registry and skip canonical-name
        // resolution for every stem. Seeding here is idempotent (upsert) so this is a safe no-op
        // once the callback has already landed.
        var registry = stemRegistryDao.observeAll().first()
        if (registry.isEmpty()) {
            stemRegistryDao.upsertAll(DefaultStemRegistry.seed())
            registry = stemRegistryDao.observeAll().first()
        }

        roots.filter { it.type == RootType.MAIN }.forEach { scanMainRoot(it) }
        roots.filter { it.type == RootType.INSTRUMENTAL }.forEach { scanInstrumentalRoot(it) }
        roots.filter { it.type == RootType.STEMS }.forEach { scanStemsRoot(it, registry) }
    }

    private suspend fun scanMainRoot(root: Root) {
        val audioFiles = fileTreeSource.walk(root.treeUri).filter { !it.isDirectory && isAudioFile(it.relPath) }

        for (node in audioFiles) {
            val folderRelPath = node.relPath.substringBeforeLast('/', missingDelimiterValue = "")
            val folder = getOrCreateFolder(root.id, folderRelPath)
            val tags = tagExtractor.extract(node.docUri)
            val fileName = node.relPath.substringAfterLast('/')
            val existing = songDao.findByDocUri(node.docUri)

            val song = Song(
                id = existing?.id ?: 0,
                folderId = folder.id,
                normKey = VariantMatching.normalizeRelPath(node.relPath),
                fileName = fileName,
                docUri = node.docUri,
                title = tags?.title ?: fileName.substringBeforeLast('.'),
                artist = tags?.artist,
                albumArtist = tags?.albumArtist,
                album = tags?.album,
                trackNo = tags?.trackNo,
                trackTotal = tags?.trackTotal,
                discNo = tags?.discNo,
                year = tags?.year,
                genre = tags?.genre,
                composer = tags?.composer,
                comment = tags?.comment,
                durationMs = tags?.durationMs ?: 0,
                codec = tags?.codec,
                sampleRate = tags?.sampleRate,
                bitrate = tags?.bitrate,
                channels = tags?.channels,
                rating = existing?.rating ?: 0,
                favorite = existing?.favorite ?: false,
                addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                fileMtime = node.mtime,
                fileSize = node.size,
                missing = false,
            )
            songDao.upsert(song)
        }
    }

    private suspend fun scanInstrumentalRoot(root: Root) {
        val audioFiles = fileTreeSource.walk(root.treeUri).filter { !it.isDirectory && isAudioFile(it.relPath) }

        for (node in audioFiles) {
            val normKey = VariantMatching.normalizeRelPath(node.relPath, VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES)
            val mainSong = songDao.findByNormKey(normKey)
            if (mainSong == null) {
                Timber.i("Orphan instrumental (no main match): %s", node.relPath)
                continue
            }
            val tags = tagExtractor.extract(node.docUri)
            variantDao.upsert(
                Variant(
                    songId = mainSong.id,
                    type = VariantType.INSTRUMENTAL,
                    docUri = node.docUri,
                    codec = tags?.codec,
                    sampleRate = tags?.sampleRate,
                    durationMs = tags?.durationMs,
                    status = VariantStatus.OK,
                ),
            )
        }
    }

    private suspend fun scanStemsRoot(root: Root, registry: List<StemRegistryEntry>) {
        val nodes = fileTreeSource.walk(root.treeUri)

        for (dirNode in nodes.filter { it.isDirectory }) {
            // stripLastSegmentExtension = false: dirNode.relPath names a directory, not a file —
            // it has no real extension to strip (see VariantMatching.normalizeRelPath kdoc).
            val normKey = VariantMatching.normalizeRelPath(
                dirNode.relPath,
                VariantMatching.DEFAULT_STEMS_SUFFIXES,
                stripLastSegmentExtension = false,
            )
            val mainSong = songDao.findByNormKey(normKey) ?: continue

            val stemFiles = nodes.filter {
                !it.isDirectory && isAudioFile(it.relPath) && it.relPath.substringBeforeLast('/') == dirNode.relPath
            }
            if (stemFiles.isEmpty()) continue

            val existingStemSet = stemSetDao.getBySong(mainSong.id)
            val stemSetId = stemSetDao.upsert(
                StemSet(
                    id = existingStemSet?.id ?: 0,
                    songId = mainSong.id,
                    dirDocUri = dirNode.docUri,
                    dirRelPath = dirNode.relPath,
                ),
            )

            val stems = stemFiles.mapIndexed { index, file ->
                val fileStem = file.relPath.substringAfterLast('/').substringBeforeLast('.')
                val rawName = VariantMatching.extractStemName(fileStem) ?: fileStem
                val tags = tagExtractor.extract(file.docUri)
                Stem(
                    stemSetId = stemSetId,
                    rawName = rawName,
                    canonicalName = resolveCanonicalStemName(rawName, registry),
                    docUri = file.docUri,
                    durationMs = tags?.durationMs,
                    fileOrder = index,
                )
            }
            stemDao.deleteByStemSet(stemSetId)
            stemDao.upsertAll(stems)
        }
    }

    private fun resolveCanonicalStemName(name: String, registry: List<StemRegistryEntry>): String? =
        registry.firstOrNull { entry ->
            entry.canonicalName.equals(name, ignoreCase = true) || entry.aliases.any { it.equals(name, ignoreCase = true) }
        }?.canonicalName

    private suspend fun getOrCreateFolder(rootId: Long, relPath: String): Folder {
        folderDao.findByRelPath(rootId, relPath)?.let { return it }
        val parentRelPath = relPath.substringBeforeLast('/', missingDelimiterValue = "")
        val parent = if (relPath.isNotEmpty() && parentRelPath != relPath) getOrCreateFolder(rootId, parentRelPath) else null
        val folder = Folder(rootId = rootId, relPath = relPath, parentId = parent?.id)
        val id = folderDao.upsert(folder)
        return folder.copy(id = id)
    }
}
