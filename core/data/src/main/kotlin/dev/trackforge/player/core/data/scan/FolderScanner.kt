package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.database.DefaultStemRegistry
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.core.settings.SettingsRepository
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

/** Simple shell-style glob (`*`, `?`) against a bare filename, per §19.1 ignore-pattern semantics. */
private fun globMatches(pattern: String, name: String): Boolean {
    val regex = buildString {
        append('^')
        for (c in pattern) {
            when (c) {
                '*' -> append(".*")
                '?' -> append('.')
                else -> append(Regex.escape(c.toString()))
            }
        }
        append('$')
    }
    return Regex(regex, RegexOption.IGNORE_CASE).matches(name)
}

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

/** Snapshot of the §19.1 scanner-rule settings taken once per [FolderScanner.scanAll] run. */
private data class ScanSettings(
    val instrumentalSuffixes: List<String>,
    val stemsSuffixes: List<String>,
    val lenientLeadingTrackNumbers: Boolean,
    val respectNoMedia: Boolean,
    val ignorePatterns: List<String>,
    val minimumDurationFilterEnabled: Boolean,
    val minimumDurationSeconds: Int,
)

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
    private val settingsRepository: SettingsRepository,
    private val libraryHealthDao: LibraryHealthDao,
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
        val settings = loadScanSettings()

        roots.filter { it.type == RootType.MAIN }.forEach { scanMainRoot(it, settings) }
        roots.filter { it.type == RootType.INSTRUMENTAL }.forEach { scanInstrumentalRoot(it, settings) }
        roots.filter { it.type == RootType.STEMS }.forEach { scanStemsRoot(it, registry, settings) }
    }

    private suspend fun loadScanSettings() = ScanSettings(
        instrumentalSuffixes = settingsRepository.instrumentalSuffixes.first(),
        stemsSuffixes = settingsRepository.stemsSuffixes.first(),
        lenientLeadingTrackNumbers = settingsRepository.lenientIgnoreLeadingTrackNumbers.first(),
        respectNoMedia = settingsRepository.respectNoMedia.first(),
        ignorePatterns = settingsRepository.ignorePatterns.first(),
        minimumDurationFilterEnabled = settingsRepository.minimumDurationFilterEnabled.first(),
        minimumDurationSeconds = settingsRepository.minimumDurationSeconds.first(),
    )

    private suspend fun scanMainRoot(root: Root, settings: ScanSettings) {
        val nodes = fileTreeSource.walk(root.treeUri)
        val persistedDocUris = mutableSetOf<String>()

        // §19.1: a folder (or any ancestor) carrying a ".nomedia" marker is excluded, recursively.
        val excludedDirs = if (settings.respectNoMedia) {
            nodes.filter { it.isDirectory }
                .filter { dir -> nodes.any { !it.isDirectory && it.relPath == "${dir.relPath}/.nomedia" } }
                .map { it.relPath }
        } else {
            emptyList()
        }

        val audioFiles = nodes
            .filter { !it.isDirectory && isAudioFile(it.relPath) }
            .filterNot { file -> excludedDirs.any { dir -> file.relPath.startsWith("$dir/") } }
            .filterNot { file ->
                val name = file.relPath.substringAfterLast('/')
                settings.ignorePatterns.any { pattern -> globMatches(pattern, name) }
            }

        for (node in audioFiles) {
            val folderRelPath = node.relPath.substringBeforeLast('/', missingDelimiterValue = "")
            val folder = getOrCreateFolder(root.id, folderRelPath)
            val tags = tagExtractor.extract(node.docUri)

            if (settings.minimumDurationFilterEnabled) {
                val durationMs = tags?.durationMs ?: 0
                if (durationMs < settings.minimumDurationSeconds * 1000L) continue
            }

            val fileName = node.relPath.substringAfterLast('/')
            val existing = songDao.findByDocUri(node.docUri)
            val normKey = VariantMatching.normalizeRelPath(
                node.relPath,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
            )

            // §5 duplicate mains: normKey collision — first root by sort order wins (roots are
            // scanned in sortOrder; within a root, first file encountered). The loser is flagged
            // for Library Health instead of becoming a second ambiguous song.
            val collision = songDao.findByNormKey(normKey)
            if (collision != null && collision.id != existing?.id) {
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.DUPLICATE_MAIN,
                        docUri = node.docUri,
                        relPath = node.relPath,
                        rootId = root.id,
                        songId = collision.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }
            // No (longer a) collision: clear any stale duplicate flag from a previous scan.
            libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.DUPLICATE_MAIN, node.docUri)

            val song = Song(
                id = existing?.id ?: 0,
                folderId = folder.id,
                normKey = normKey,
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
            persistedDocUris += node.docUri
        }

        // Reconciliation (§5 "missing files" health bucket): anything under this root that this
        // walk didn't persist has vanished (or is newly filtered out). Rows are kept and flagged,
        // never deleted — stats/history reference them, and Library Health offers Locate/Ignore.
        val vanished = songDao.getByRoot(root.id).filter { !it.missing && it.docUri !in persistedDocUris }
        if (vanished.isNotEmpty()) {
            Timber.i("Marking %d songs missing under root %d", vanished.size, root.id)
            songDao.markMissing(vanished.map { it.id })
        }
    }

    private suspend fun scanInstrumentalRoot(root: Root, settings: ScanSettings) {
        val audioFiles = fileTreeSource.walk(root.treeUri).filter { !it.isDirectory && isAudioFile(it.relPath) }

        for (node in audioFiles) {
            val normKey = VariantMatching.normalizeRelPath(
                node.relPath,
                settings.instrumentalSuffixes,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
            )
            val mainSong = songDao.findByNormKey(normKey)
            if (mainSong == null) {
                // §5/§6: orphans go to Library Health, never into the library.
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.ORPHAN_INSTRUMENTAL,
                        docUri = node.docUri,
                        relPath = node.relPath,
                        rootId = root.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }
            // Matched (possibly after its main appeared on a later scan): clear any orphan flag.
            libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.ORPHAN_INSTRUMENTAL, node.docUri)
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

    private suspend fun scanStemsRoot(root: Root, registry: List<StemRegistryEntry>, settings: ScanSettings) {
        val nodes = fileTreeSource.walk(root.treeUri)

        for (dirNode in nodes.filter { it.isDirectory }) {
            // stripLastSegmentExtension = false: dirNode.relPath names a directory, not a file —
            // it has no real extension to strip (see VariantMatching.normalizeRelPath kdoc).
            val normKey = VariantMatching.normalizeRelPath(
                dirNode.relPath,
                settings.stemsSuffixes,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
                stripLastSegmentExtension = false,
            )

            // Only directories that directly contain audio are stem-set candidates — an
            // artist/album-level directory in the stems tree is structure, not an orphan.
            val stemFiles = nodes.filter {
                !it.isDirectory && isAudioFile(it.relPath) && it.relPath.substringBeforeLast('/') == dirNode.relPath
            }
            if (stemFiles.isEmpty()) continue

            val mainSong = songDao.findByNormKey(normKey)
            if (mainSong == null) {
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.ORPHAN_STEM_SET,
                        docUri = dirNode.docUri,
                        relPath = dirNode.relPath,
                        rootId = root.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }
            libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.ORPHAN_STEM_SET, dirNode.docUri)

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
