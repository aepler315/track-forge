package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.ArtResolver
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.common.CueSheetParser
import dev.trackforge.player.core.common.FolderImage
import dev.trackforge.player.core.common.StemPackDetector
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
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.core.data.folders.VariantMapping
import dev.trackforge.player.core.data.waveform.WaveformPregenerator
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import timber.log.Timber
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton

private val AUDIO_EXTENSIONS = setOf(
    "flac", "m4a", "alac", "wav", "wave", "aiff", "aif",
    "mp3", "aac", "ogg", "oga", "opus", "wv", "ape",
    "dsf", "dff",
)

/** §4 [R4-01] relPath form: original case, Unicode NFC, `/`-separated (walk paths already use `/`). */
internal fun portableRelPath(relPath: String): String = Normalizer.normalize(relPath, Normalizer.Form.NFC)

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
    val preferCueSplit: Boolean,
    val hideCueSource: Boolean,
    val variantMapping: String,
)

/**
 * §5 scan pipeline, M1 slice: enumerate each root → tag extraction → cue sidecar split →
 * §6 variant/stem matching → persist. Quick-scan diffing and FTS indexing are later milestones;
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
    private val waveformPregenerator: WaveformPregenerator = WaveformPregenerator { },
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

        val knownStemNames = StemPackDetector.namesFromRegistry(
            registry.map { it.canonicalName to it.aliases },
        )

        // Songs only come from MAIN. If a tree was wrongly added as MAIN and retyped to
        // INSTRUMENTAL/STEMS, hide any song rows that still hang off that root.
        roots.filter { it.type != RootType.MAIN }.forEach { root ->
            val stray = songDao.getByRoot(root.id).filter { !it.missing }
            if (stray.isNotEmpty()) {
                Timber.i(
                    "Hiding %d non-canonical songs under %s root %d",
                    stray.size,
                    root.type,
                    root.id,
                )
                songDao.markMissing(stray.map { it.id })
            }
        }

        roots.filter { it.type == RootType.MAIN }.forEach {
            scanMainRoot(it, settings, knownStemNames)
        }
        roots.filter { it.type == RootType.INSTRUMENTAL }.forEach { scanInstrumentalRoot(it, settings) }
        roots.filter { it.type == RootType.STEMS }.forEach { scanStemsRoot(it, registry, settings) }

        val playable = roots.filter { it.type == RootType.MAIN }
            .flatMap { songDao.getByRoot(it.id) }
            .filter { !it.missing && !it.isCueSource }
        waveformPregenerator.pregenerate(playable)
    }

    private suspend fun loadScanSettings() = ScanSettings(
        instrumentalSuffixes = settingsRepository.instrumentalSuffixes.first(),
        stemsSuffixes = settingsRepository.stemsSuffixes.first(),
        lenientLeadingTrackNumbers = settingsRepository.lenientIgnoreLeadingTrackNumbers.first(),
        respectNoMedia = settingsRepository.respectNoMedia.first(),
        ignorePatterns = settingsRepository.ignorePatterns.first(),
        minimumDurationFilterEnabled = settingsRepository.minimumDurationFilterEnabled.first(),
        minimumDurationSeconds = settingsRepository.minimumDurationSeconds.first(),
        preferCueSplit = settingsRepository.preferCueSplit.first(),
        hideCueSource = settingsRepository.hideCueSource.first(),
        variantMapping = settingsRepository.observeValue(SettingsKeys.VARIANT_MAPPING).first(),
    )

    private suspend fun scanMainRoot(
        root: Root,
        settings: ScanSettings,
        knownStemNames: Set<String>,
    ) {
        val nodes = fileTreeSource.walk(root.treeUri)
        val persistedDocUris = mutableSetOf<String>()
        // Seeded from every existing folder (not just this root's) so effectiveDisabledTagFields can
        // walk an ancestor chain in memory; getOrCreateFolder adds newly-created folders as it goes.
        // A lazy/partial cache would miss ancestors of folders that already existed before this scan
        // (findByRelPath finds the leaf directly, without ever visiting its parents).
        val folderCache = folderDao.getAll().associateByTo(mutableMapOf()) { it.id }

        // §19.1: a folder (or any ancestor) carrying a ".nomedia" marker is excluded, recursively.
        val excludedDirs = if (settings.respectNoMedia) {
            nodes.filter { it.isDirectory }
                .filter { dir -> nodes.any { !it.isDirectory && it.relPath == "${dir.relPath}/.nomedia" } }
                .map { it.relPath }
        } else {
            emptyList()
        }

        // Stem-pack dirs under a MAIN tree (Artist/Album/Song/drums.flac) must never become songs.
        val stemPackDirs = detectStemPackDirs(nodes, knownStemNames)
        if (stemPackDirs.isNotEmpty()) {
            Timber.i(
                "Skipping %d stem-pack folders under MAIN root %d (not library songs)",
                stemPackDirs.size,
                root.id,
            )
        }

        val imagesByFolder = nodes
            .filter { !it.isDirectory && ArtResolver.isImageFile(it.relPath.substringAfterLast('/')) }
            .filterNot { file -> excludedDirs.any { dir -> file.relPath.startsWith("$dir/") } }
            .groupBy { it.relPath.substringBeforeLast('/', missingDelimiterValue = "") }

        val audioFiles = nodes
            .filter { !it.isDirectory && isAudioFile(it.relPath) }
            .filterNot { file -> excludedDirs.any { dir -> file.relPath.startsWith("$dir/") } }
            .filterNot { file ->
                val parent = file.relPath.substringBeforeLast('/', missingDelimiterValue = "")
                parent in stemPackDirs
            }
            .filterNot { file ->
                val name = file.relPath.substringAfterLast('/')
                settings.ignorePatterns.any { pattern -> globMatches(pattern, name) }
            }

        for (node in audioFiles) {
            val folderRelPath = node.relPath.substringBeforeLast('/', missingDelimiterValue = "")
            val folder = getOrCreateFolder(root.id, folderRelPath, folderCache)
            val tags = tagExtractor.extract(node.docUri)

            if (tags != null && settings.minimumDurationFilterEnabled) {
                if (tags.durationMs < settings.minimumDurationSeconds * 1000L) continue
            }

            val fileName = node.relPath.substringAfterLast('/')
            val relPath = portableRelPath(node.relPath)
            // §4 identity first (survives a changed SAF docUri cache), then the legacy docUri.
            val existing = songDao.findByIdentity(root.id, relPath, 0) ?: songDao.findByDocUri(node.docUri)
            val normKey = VariantMatching.normalizeRelPath(
                node.relPath,
                suffixes = settings.instrumentalSuffixes + settings.stemsSuffixes,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
            )

            // §5 duplicate mains: normKey collision — first root by sort order wins (roots are
            // scanned in sortOrder; within a root, first file encountered). The loser is flagged
            // for Library Health instead of becoming a second ambiguous song.
            val collision = songDao.findByNormKey(normKey)
            if (collision != null && collision.id != existing?.id) {
                // If it's in a MAIN root and looks like an instrumental, try to add it as a variant
                // instead of just flagging it as a duplicate.
                if (node.relPath.lowercase().contains("instrumental")) {
                     val tags = tagExtractor.extract(node.docUri)
                     variantDao.upsert(
                        Variant(
                            songId = collision.id,
                            type = VariantType.INSTRUMENTAL,
                            docUri = node.docUri,
                            codec = tags?.codec,
                            sampleRate = tags?.sampleRate,
                            durationMs = tags?.durationMs,
                            status = VariantStatus.OK,
                            rootId = root.id,
                            relPath = relPath,
                        )
                    )
                    // Clear any stale duplicate flag since we handled it as a variant.
                    libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.DUPLICATE_MAIN, node.docUri)
                    continue
                }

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

            val fileNameStem = fileName.substringBeforeLast('.')
            val folderSegments = folderRelPath.split('/').filter { it.isNotEmpty() }
            val mask = effectiveDisabledTagFields(folder, folderCache)
            val folderImages = imagesByFolder[folderRelPath].orEmpty().map {
                FolderImage(fileName = it.relPath.substringAfterLast('/'), docUri = it.docUri)
            }
            val artSource = ArtResolver.resolve(
                audioDocUri = node.docUri,
                hasEmbeddedArt = tags?.hasEmbeddedArt == true,
                folderImages = folderImages,
                userAssigned = ArtSource.userAssigned(existing?.artSource),
            )

            val song = Song(
                id = existing?.id ?: 0,
                folderId = folder.id,
                normKey = normKey,
                fileName = fileName,
                docUri = node.docUri,
                title = if (TagMaskField.TITLE in mask) {
                    TagMaskDerivation.deriveTitle(fileNameStem)
                } else {
                    tags?.title ?: fileNameStem
                },
                artist = if (TagMaskField.ARTIST in mask) TagMaskDerivation.deriveArtist(folderSegments) else tags?.artist,
                albumArtist = if (TagMaskField.ALBUM_ARTIST in mask) {
                    TagMaskDerivation.deriveArtist(folderSegments)
                } else {
                    tags?.albumArtist
                },
                album = if (TagMaskField.ALBUM in mask) TagMaskDerivation.deriveAlbum(folderSegments) else tags?.album,
                trackNo = if (TagMaskField.TRACK in mask) TagMaskDerivation.deriveTrackNo(fileNameStem) else tags?.trackNo,
                trackTotal = tags?.trackTotal,
                discNo = if (TagMaskField.DISC in mask) TagMaskDerivation.deriveDiscNo(folderSegments) else tags?.discNo,
                year = if (TagMaskField.YEAR in mask) TagMaskDerivation.deriveYear(folderSegments) else tags?.year,
                genre = if (TagMaskField.GENRE in mask) null else tags?.genre,
                composer = if (TagMaskField.COMPOSER in mask) null else tags?.composer,
                comment = if (TagMaskField.COMMENT in mask) null else tags?.comment,
                durationMs = tags?.durationMs ?: 0,
                codec = tags?.codec,
                sampleRate = tags?.sampleRate,
                bitrate = tags?.bitrate,
                channels = tags?.channels,
                rating = existing?.rating ?: 0,
                favorite = existing?.favorite ?: false,
                addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                artSource = artSource,
                fileMtime = node.mtime,
                fileSize = node.size,
                missing = false,
                rootId = root.id,
                relPath = relPath,
                cueTrackNo = 0,
            )
            val songId = songDao.upsert(song)
            persistedDocUris += node.docUri
            if (tags == null) {
                // §5 decode failures: the file is still a library song (filename-derived tags)
                // so Locate/browse keep working; Health flags it until a later scan can decode.
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.DECODE_FAILURE,
                        docUri = node.docUri,
                        relPath = node.relPath,
                        rootId = root.id,
                        songId = songId,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            } else {
                libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.DECODE_FAILURE, node.docUri)
            }
        }

        if (settings.preferCueSplit) {
            resolveCueSheets(root, nodes, folderCache, settings, persistedDocUris)
        }

        // Reconciliation (§5 "missing files" health bucket): anything under this root that this
        // walk didn't persist has vanished (or is newly filtered out). Rows are kept and flagged,
        // never deleted — stats/history reference them, and Library Health offers Locate/Ignore.
        // Cue children use synthetic docUris (source#cue=N) and are counted via persistedDocUris.
        val vanished = songDao.getByRoot(root.id).filter { !it.missing && it.docUri !in persistedDocUris }
        if (vanished.isNotEmpty()) {
            Timber.i("Marking %d songs missing under root %d", vanished.size, root.id)
            songDao.markMissing(vanished.map { it.id })
        }
    }

    /**
     * §5 cue support: sidecar `.cue` next to a main audio file becomes one [Song] row per TRACK
     * with cueStartMs/cueEndMs. Source row is flagged [Song.isCueSource] when hide is on.
     */
    private suspend fun resolveCueSheets(
        root: Root,
        nodes: List<TreeNode>,
        folderCache: MutableMap<Long, Folder>,
        settings: ScanSettings,
        persistedDocUris: MutableSet<String>,
    ) {
        val cueFiles = nodes.filter { !it.isDirectory && it.relPath.lowercase().endsWith(".cue") }
        for (cueNode in cueFiles) {
            val bytes = fileTreeSource.readBytes(cueNode.docUri) ?: continue
            val sheet = try {
                CueSheetParser.parse(CueSheetParser.decodeCueBytes(bytes))
            } catch (t: Throwable) {
                Timber.w(t, "Broken cue: %s", cueNode.relPath)
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.BROKEN_CUE,
                        docUri = cueNode.docUri,
                        relPath = cueNode.relPath,
                        rootId = root.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }
            if (sheet.tracks.isEmpty()) {
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.BROKEN_CUE,
                        docUri = cueNode.docUri,
                        relPath = cueNode.relPath,
                        rootId = root.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }

            val dir = cueNode.relPath.substringBeforeLast('/', missingDelimiterValue = "")
            val referencedName = sheet.fileName
                ?: cueNode.relPath.substringAfterLast('/').removeSuffix(".cue") + ".flac"
            val sourceNode = nodes.firstOrNull { node ->
                !node.isDirectory &&
                    isAudioFile(node.relPath) &&
                    node.relPath.substringBeforeLast('/', missingDelimiterValue = "") == dir &&
                    node.relPath.substringAfterLast('/').equals(referencedName, ignoreCase = true)
            } ?: nodes.firstOrNull { node ->
                // Fallback: same basestem as the .cue (album.cue → album.flac).
                !node.isDirectory &&
                    isAudioFile(node.relPath) &&
                    node.relPath.substringBeforeLast('/', "") == dir &&
                    node.relPath.substringAfterLast('/').substringBeforeLast('.')
                        .equals(cueNode.relPath.substringAfterLast('/').substringBeforeLast('.'), ignoreCase = true)
            }
            if (sourceNode == null) {
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.BROKEN_CUE,
                        docUri = cueNode.docUri,
                        relPath = cueNode.relPath,
                        rootId = root.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }

            val sourceSong = songDao.findByIdentity(root.id, portableRelPath(sourceNode.relPath), 0)
                ?: songDao.findByDocUri(sourceNode.docUri)
            if (sourceSong == null) {
                libraryHealthDao.insertIfAbsent(
                    LibraryHealthIssue(
                        type = HealthIssueType.BROKEN_CUE,
                        docUri = cueNode.docUri,
                        relPath = cueNode.relPath,
                        rootId = root.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                continue
            }
            libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.BROKEN_CUE, cueNode.docUri)
            val sourceDuration = sourceSong.durationMs
            val tracksWithEnds = sheet.tracks.mapIndexed { index, track ->
                val end = track.endMs ?: sourceDuration.takeIf { it > 0 }
                track.copy(endMs = end)
            }

            for (track in tracksWithEnds) {
                val childDocUri = "${sourceSong.docUri}#cue=${track.number}"
                val sourceRelPath = portableRelPath(sourceNode.relPath)
                val existing = songDao.findByIdentity(root.id, sourceRelPath, track.number)
                    ?: songDao.findByDocUri(childDocUri)
                val endMs = track.endMs
                val durationMs = if (endMs != null && endMs > track.startMs) endMs - track.startMs else 0L
                val child = Song(
                    id = existing?.id ?: 0,
                    folderId = sourceSong.folderId,
                    normKey = "${sourceSong.normKey}/cue/${track.number}",
                    fileName = sourceSong.fileName,
                    docUri = childDocUri,
                    title = track.title ?: "Track ${track.number}",
                    artist = track.performer ?: sourceSong.artist,
                    albumArtist = sourceSong.albumArtist,
                    album = sheet.title ?: sourceSong.album,
                    trackNo = track.number,
                    trackTotal = tracksWithEnds.size,
                    discNo = sourceSong.discNo,
                    year = sourceSong.year,
                    genre = sourceSong.genre,
                    composer = sourceSong.composer,
                    comment = sourceSong.comment,
                    durationMs = durationMs,
                    codec = sourceSong.codec,
                    sampleRate = sourceSong.sampleRate,
                    bitDepth = sourceSong.bitDepth,
                    bitrate = sourceSong.bitrate,
                    channels = sourceSong.channels,
                    isCueChild = true,
                    isCueSource = false,
                    cueSourceSongId = sourceSong.id,
                    cueStartMs = track.startMs,
                    cueEndMs = track.endMs,
                    artSource = sourceSong.artSource,
                    rating = existing?.rating ?: 0,
                    favorite = existing?.favorite ?: false,
                    addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                    fileMtime = sourceNode.mtime,
                    fileSize = sourceNode.size,
                    missing = false,
                    rootId = root.id,
                    relPath = sourceRelPath,
                    cueTrackNo = track.number,
                )
                songDao.upsert(child)
                persistedDocUris += childDocUri
            }

            // Hide the continuous source file when the setting is on (default).
            if (settings.hideCueSource) {
                songDao.upsert(sourceSong.copy(isCueSource = true, isCueChild = false))
            } else if (sourceSong.isCueSource) {
                songDao.upsert(sourceSong.copy(isCueSource = false))
            }
            persistedDocUris += sourceSong.docUri
        }
    }

    /** §6: global pair matches any main; per-root mapping only matches the pinned MAIN tree. */
    private suspend fun resolveMainSong(
        normKey: String,
        variantRoot: Root,
        existingSongId: Long?,
        settings: ScanSettings,
    ): Song? {
        val perRoot = VariantMapping.isPerRoot(settings.variantMapping)
        if (perRoot) {
            val mapped = variantRoot.mappedMainRootId ?: return null
            songDao.findByNormKeyInRoot(normKey, mapped)?.let { return it }
            val existing = existingSongId?.let { songDao.getById(it) } ?: return null
            val folder = folderDao.getById(existing.folderId) ?: return null
            return existing.takeIf { folder.rootId == mapped }
        }
        return songDao.findByNormKey(normKey) ?: existingSongId?.let { songDao.getById(it) }
    }

    private suspend fun scanInstrumentalRoot(root: Root, settings: ScanSettings) {
        val audioFiles = fileTreeSource.walk(root.treeUri).filter { !it.isDirectory && isAudioFile(it.relPath) }

        for (node in audioFiles) {
            val normKey = VariantMatching.normalizeRelPath(
                node.relPath,
                settings.instrumentalSuffixes,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
            )
            val mainSong = resolveMainSong(
                normKey = normKey,
                variantRoot = root,
                existingSongId = variantDao.findByDocUri(node.docUri)?.songId,
                settings = settings,
            )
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
                    rootId = root.id,
                    relPath = portableRelPath(node.relPath),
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

            val mainSong = resolveMainSong(
                normKey = normKey,
                variantRoot = root,
                existingSongId = stemSetDao.findByDirDocUri(dirNode.docUri)?.songId,
                settings = settings,
            )
            if (mainSong == null) {
                // Unmatched-stem flags only apply inside a matched set (§5).
                for (file in stemFiles) {
                    libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.UNMATCHED_STEM_FILE, file.docUri)
                }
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
                    rootId = root.id,
                ),
            )

            val candidates = stemFiles.map { file ->
                val fileStem = file.relPath.substringAfterLast('/').substringBeforeLast('.')
                // Preferred: drums.flac → "drums"; legacy: "… (Bass)" → "Bass".
                val rawName = VariantMatching.resolveStemRawName(fileStem)
                val canonical = resolveCanonicalStemName(rawName, registry)
                Triple(file, rawName, canonical)
            }
            // §5 unmatched stem files: name collisions inside a matched set. First file by
            // walk order wins the stem slot; later files that resolve to the same identity
            // (canonical, else raw, case-insensitive) are Health-flagged and not mixed.
            val winners = mutableListOf<Triple<TreeNode, String, String?>>()
            for (group in candidates.groupBy { (_, raw, canonical) ->
                (canonical ?: raw).lowercase()
            }.values) {
                winners += group.first()
                for (loser in group.drop(1)) {
                    val file = loser.first
                    libraryHealthDao.insertIfAbsent(
                        LibraryHealthIssue(
                            type = HealthIssueType.UNMATCHED_STEM_FILE,
                            docUri = file.docUri,
                            relPath = file.relPath,
                            rootId = root.id,
                            songId = mainSong.id,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            for ((file, _, _) in winners) {
                libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.UNMATCHED_STEM_FILE, file.docUri)
            }

            val stems = winners.mapIndexed { index, (file, rawName, canonical) ->
                val tags = tagExtractor.extract(file.docUri)
                Stem(
                    stemSetId = stemSetId,
                    rawName = rawName,
                    canonicalName = canonical,
                    docUri = file.docUri,
                    durationMs = tags?.durationMs,
                    fileOrder = index,
                    relPath = portableRelPath(file.relPath),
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

    /**
     * Parent-directory paths (relPath) that look like stem packs — audio files inside are
     * not canonical songs when discovered under a MAIN root.
     */
    private fun detectStemPackDirs(
        nodes: List<TreeNode>,
        knownStemNames: Set<String>,
    ): Set<String> {
        val byParent = nodes
            .filter { !it.isDirectory && isAudioFile(it.relPath) }
            .groupBy { it.relPath.substringBeforeLast('/', missingDelimiterValue = "") }
        return byParent.filter { (_, files) ->
            val stems = files.map { it.relPath.substringAfterLast('/').substringBeforeLast('.') }
            StemPackDetector.isStemPackDirectory(stems, knownStemNames)
        }.keys.toSet()
    }

    private suspend fun getOrCreateFolder(rootId: Long, relPath: String, folderCache: MutableMap<Long, Folder>): Folder {
        folderDao.findByRelPath(rootId, relPath)?.let {
            folderCache[it.id] = it
            return it
        }
        val parentRelPath = relPath.substringBeforeLast('/', missingDelimiterValue = "")
        val parent = if (relPath.isNotEmpty() && parentRelPath != relPath) {
            getOrCreateFolder(rootId, parentRelPath, folderCache)
        } else {
            null
        }
        val folder = Folder(rootId = rootId, relPath = relPath, parentId = parent?.id)
        val id = folderDao.upsert(folder)
        val created = folder.copy(id = id)
        folderCache[id] = created
        return created
    }

    /**
     * Union of [folder]'s own §5 tag mask with every ancestor's — a tag mask set on an album or
     * artist folder is meant to describe every track underneath it, so unlike [FolderFlag] (which
     * needs an explicit per-flag recursive bit), the tag mask is unconditionally cumulative.
     *
     * [visited] guards against a cyclic parentId chain — never expected from real autoIncrement
     * ids, but cheap to guard against a hang outright rather than trust that invariant forever.
     */
    private fun effectiveDisabledTagFields(folder: Folder, folderCache: Map<Long, Folder>): Set<TagMaskField> {
        val result = folder.disabledTagFields.toMutableSet()
        val visited = mutableSetOf(folder.id)
        var parent = folder.parentId?.let(folderCache::get)
        while (parent != null && visited.add(parent.id)) {
            result += parent.disabledTagFields
            parent = parent.parentId?.let(folderCache::get)
        }
        return result
    }
}
