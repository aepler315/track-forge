package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.ArtResolver
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.common.CueSheet
import dev.trackforge.player.core.common.CueSheetParser
import dev.trackforge.player.core.common.FolderImage
import dev.trackforge.player.core.common.LooseVariantMatcher
import dev.trackforge.player.core.common.StemPackDetector
import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.data.folders.VariantMapping
import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.data.waveform.WaveformPregenerator
import dev.trackforge.player.core.data.search.SearchIndexMaintainer
import dev.trackforge.player.core.database.DefaultStemRegistry
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.SongKeyRow
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.EffectiveFlags
import dev.trackforge.player.core.model.EffectiveFlags.toFlagNode
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.SongTagValue
import dev.trackforge.player.core.model.RatingSource
import dev.trackforge.player.core.model.FolderRule
import dev.trackforge.player.core.model.TagMaskJson
import dev.trackforge.player.core.database.dao.SongTagValueDao
import dev.trackforge.player.core.database.dao.FolderRuleDao
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.TagValueField
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.EmptyCoroutineContext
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

/** SQLite's default bound-variable limit is 999; chunk IN (...) writes well below it. */
private const val SQL_CHUNK = 500

/** BN-468: remote files read at the same time, and how many are read before they are stored. */
private const val REMOTE_READERS = 6
private const val REMOTE_READ_BATCH = 48

/** §4 [R4-01] relPath form: original case, Unicode NFC, `/`-separated (walk paths already use `/`). */
internal fun portableRelPath(relPath: String): String = Normalizer.normalize(relPath, Normalizer.Form.NFC)

internal fun isAudioFile(path: String): Boolean =
    path.substringAfterLast('.', missingDelimiterValue = "").lowercase() in AUDIO_EXTENSIONS

internal fun parentOf(relPath: String): String = relPath.substringBeforeLast('/', missingDelimiterValue = "")

/** §5 R5-36 / §6 R6-15: cue child normKey = source normKey + `#NN` (two-digit cue index). */
internal fun cueChildNormKey(sourceNormKey: String, trackNo: Int): String =
    sourceNormKey + "#" + trackNo.toString().padStart(2, '0')

/** §19.1 Cue source precedence (sidecar | embedded); the other source fills in when absent. */
internal const val CUE_SOURCE_PRECEDENCE_KEY = "library.cueSourcePrecedence"
internal const val CUE_SOURCE_EMBEDDED = "embedded"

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
    val cueSourcePrecedence: String = "sidecar",
) {
    val filter = ScanFilter(
        respectNoMedia = respectNoMedia,
        ignorePatterns = ignorePatterns,
        minimumDurationMs = if (minimumDurationFilterEnabled) minimumDurationSeconds * 1000L else null,
    )

    /** The stems scan never applies the minimum-duration filter (§19.1; a short stem is still a stem). */
    val stemsFilter = ScanFilter(respectNoMedia, ignorePatterns, minimumDurationMs = null)
}

/** Progress of a running scan, for the worker's progress data and foreground notification. */
data class ScanProgress(
    val rootIndex: Int,
    val rootCount: Int,
    val done: Int,
    val total: Int,
    /** The songs of a remote root are in the library already; their files are now read (BN-468). */
    val readingDetails: Boolean = false,
)

/** What one [FolderScanner.scanAll] run did — observability and test assertions. */
data class ScanReport(
    val mode: ScanMode,
    /** Roots that were not enumerated, with the availability written for them (null = left as is). */
    val skippedRoots: Map<Long, RootAvailability?>,
    val tagReads: Int,
    val markedMissing: Int,
    val moved: Int,
    /** §5 [R5-19]: rows newly marked rule-excluded (hidden, not missing). */
    val markedExcluded: Int = 0,
)

/**
 * In-memory normKey → songs index (§5 performance budget): built once per scan from a single
 * projection query and kept current as the scan writes, so duplicate-main detection and
 * variant/stem matching never issue a per-file lookup.
 */
private class NormKeyIndex(rows: List<SongKeyRow>) {
    private val byKey = HashMap<String, MutableList<SongKeyRow>>()
    private val byId = HashMap<Long, SongKeyRow>()

    init {
        rows.forEach { put(it) }
    }

    /** Moves whenever a variant could match differently than before. */
    var revision = 0
        private set

    fun put(row: SongKeyRow) {
        if (byId[row.id] != row) revision++
        byId.put(row.id, row)?.let { old -> byKey[old.normKey]?.removeAll { it.id == row.id } }
        val list = byKey.getOrPut(row.normKey) { mutableListOf() }
        val at = list.indexOfFirst { it.id > row.id }.let { if (it < 0) list.size else it }
        list.add(at, row)
    }

    fun setMissing(id: Long, missing: Boolean) {
        byId[id]?.let { put(it.copy(missing = missing)) }
    }

    fun get(id: Long): SongKeyRow? = byId[id]

    /** First song by id with [normKey] (the old `findByNormKey … LIMIT 1`). */
    fun first(normKey: String): SongKeyRow? = byKey[normKey]?.firstOrNull()

    fun firstPresent(normKey: String): SongKeyRow? = byKey[normKey]?.firstOrNull { !it.missing }

    /** (normKey, id) of every present song, in one root or in all: the loose matcher's input. */
    fun present(rootId: Long?): List<Pair<String, Long>> =
        byId.values.filter { !it.missing && (rootId == null || it.rootId == rootId) }.map { it.normKey to it.id }

    fun firstInRoot(normKey: String, rootId: Long): SongKeyRow? = byKey[normKey]?.firstOrNull { it.rootId == rootId }
}

/** Health rows written insert-if-absent / delete-if-present against one prefetched snapshot. */
private class HealthWriter(private val dao: LibraryHealthDao, existing: List<LibraryHealthIssue>) {
    private val present = existing.mapTo(HashSet()) { it.type to it.docUri }
    private val byType = existing.groupBy { it.type }

    suspend fun flag(type: HealthIssueType, docUri: String, relPath: String, rootId: Long, songId: Long? = null) {
        if (present.add(type to docUri)) {
            dao.insertIfAbsent(
                LibraryHealthIssue(
                    type = type,
                    docUri = docUri,
                    relPath = relPath,
                    rootId = rootId,
                    songId = songId,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    suspend fun clear(type: HealthIssueType, docUri: String) {
        if (present.remove(type to docUri)) dao.deleteByTypeAndDocUri(type, docUri)
    }

    /** The user's Ignore decisions survive rescans, so an ignored file is not matched by guesswork. */
    private val ignored = existing.filter { it.ignored }.mapTo(HashSet()) { it.type to it.docUri }

    fun isIgnored(type: HealthIssueType, docUri: String): Boolean = (type to docUri) in ignored

    /** Rows of [type] under [rootId] that existed before this scan. */
    fun preexisting(type: HealthIssueType, rootId: Long): List<LibraryHealthIssue> =
        byType[type].orEmpty().filter { it.rootId == rootId }
}

/** Per-scan shared state. */
private class ScanSession(
    val mode: ScanMode,
    val settings: ScanSettings,
    val index: NormKeyIndex,
    val health: HealthWriter,
    val registry: List<StemRegistryEntry>,
    val knownStemNames: Set<String>,
) {
    var tagReads = 0
    var markedMissing = 0
    var markedExcluded = 0
    var moved = 0
    val skippedRoots = LinkedHashMap<Long, RootAvailability?>()
}

/**
 * §5 scan pipeline: per root — availability check → enumerate (rule-filtered) → diff (QUICK:
 * by relPath, size, mtime) → move detection → tag extraction for new/changed files → per-folder
 * transactional persist → cue resolution → reconciliation (missing only after a successful
 * enumeration) → folder pruning; then §6 variant/stem matching. Runs off the main thread —
 * [ScanWorker] supplies the dispatcher.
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
    private val rootAccess: RootAccess = RootAccess.AlwaysAvailable,
    private val transactions: ScanTransactionRunner = ScanTransactionRunner.Direct,
    /** §4 `song_tag_values`, kept in step with every song write (null in fake-DAO tests). */
    private val songTagValueDao: SongTagValueDao? = null,
    /** §4 `folder_rules`: seeds regenerated folder rows so rules survive regeneration (null in tests). */
    private val folderRuleDao: FolderRuleDao? = null,
    /** §7 `search_index` follows every song write (null in tests that do not search). */
    private val searchIndex: SearchIndexMaintainer? = null,
) {

    /**
     * Scans every enabled root. [mode] defaults to FULL (re-read every tag) for direct callers;
     * [ScanWorker] passes the scheduled mode.
     */
    suspend fun scanAll(
        mode: ScanMode = ScanMode.FULL,
        onProgress: suspend (ScanProgress) -> Unit = {},
    ): ScanReport {
        fileTreeSource.beginScan()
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
        val session = ScanSession(
            mode = mode,
            settings = settings,
            index = NormKeyIndex(songDao.getKeyIndex()),
            health = HealthWriter(libraryHealthDao, libraryHealthDao.getAll()),
            registry = registry,
            knownStemNames = StemPackDetector.namesFromRegistry(registry.map { it.canonicalName to it.aliases }),
        )

        val ordered = roots.filter { it.type == RootType.MAIN } +
            roots.filter { it.type == RootType.INSTRUMENTAL } +
            roots.filter { it.type == RootType.STEMS }
        val enumeratedMain = mutableListOf<Root>()
        // One root's failure never aborts the others (§5 R5-05); its rows stay unchanged.
        suspend fun guarded(root: Root, step: suspend () -> Unit) = try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Scan of root %d failed; its rows are left unchanged", root.id)
            session.skippedRoots[root.id] = null
        }
        fun progressOf(root: Root, details: Boolean = false): suspend (Int, Int) -> Unit = { done, total ->
            onProgress(ScanProgress(ordered.indexOf(root), ordered.size, done, total, details))
        }
        suspend fun scanVariants() = ordered.filter { it.type != RootType.MAIN }.forEach { root ->
            guarded(root) {
                if (root.type == RootType.STEMS) {
                    scanStemsRoot(root, session, progressOf(root))
                } else {
                    scanInstrumentalRoot(root, session, progressOf(root))
                }
            }
        }

        // BN-468: a remote main root is stored from its listing first, then the variants are
        // matched, and only then are its files read, which takes long.
        val unfinished = mutableListOf<Pair<Root, suspend () -> Unit>>()
        for (root in ordered.filter { it.type == RootType.MAIN }) {
            guarded(root) {
                val finish = scanMainRoot(root, session, progressOf(root), progressOf(root, details = true)) ?: return@guarded
                if (PlexUris.isPlex(root.treeUri)) {
                    unfinished += root to finish
                } else {
                    finish()
                    enumeratedMain += root
                }
            }
        }
        scanVariants()
        if (unfinished.isNotEmpty()) {
            val matched = session.index.revision
            for ((root, finish) in unfinished) {
                guarded(root) {
                    finish()
                    enumeratedMain += root
                }
            }
            // Reading added or renamed something a variant may belong to (a cue track, a new key).
            if (session.index.revision != matched) scanVariants()
        }

        val playable = enumeratedMain
            .flatMap { songDao.getByRootForScan(it.id) }
            .filter { !it.missing && !it.excluded && !it.isCueSource }
        waveformPregenerator.pregenerate(playable)

        return ScanReport(
            mode = mode,
            skippedRoots = session.skippedRoots.toMap(),
            tagReads = session.tagReads,
            markedMissing = session.markedMissing,
            moved = session.moved,
            markedExcluded = session.markedExcluded,
        )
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
        cueSourcePrecedence = settingsRepository.observeValue(CUE_SOURCE_PRECEDENCE_KEY).first(),
    )

    /**
     * §5 R5-04/R5-17: availability check, then a full rule-filtered enumeration. Null when the
     * root must be skipped — no reconciliation, no missing marks, no Health clearing.
     */
    private suspend fun enumerate(root: Root, filter: ScanFilter, session: ScanSession, hadContent: Boolean): TreeWalk? {
        val availability = rootAccess.check(root)
        if (availability != RootAvailability.OK) {
            Timber.i("Skipping root %d: %s", root.id, availability)
            rootDao.setAvailability(root.id, availability)
            session.skippedRoots[root.id] = availability
            return null
        }
        val walk = try {
            fileTreeSource.walkFiltered(root.treeUri, filter)
        } catch (e: TreeQueryException) {
            val next = when (e.kind) {
                TreeQueryException.Kind.PERMISSION_LOST -> RootAvailability.PERMISSION_LOST
                TreeQueryException.Kind.UNAVAILABLE -> RootAvailability.UNMOUNTED
            }
            Timber.w(e, "Enumeration of root %d failed (%s); skipping it", root.id, next)
            rootDao.setAvailability(root.id, next)
            session.skippedRoots[root.id] = next
            return null
        }
        if (walk.rootChildCount == 0 && hadContent) {
            // R5-17: an empty listing for a root that had content is treated as a failed query.
            Timber.w("Root %d listed zero children but had content; reconciliation aborted", root.id)
            session.skippedRoots[root.id] = null
            return null
        }
        session.skippedRoots.remove(root.id) // a first variant pass may have failed
        return walk
    }

    /**
     * Per-MAIN-root scan state shared by the persist and cue passes: what this scan read from
     * each source file (embedded cue, list values), keyed by portable relPath.
     */
    private class MainRootState {
        /** relPaths whose tags were read in this scan (the QUICK fast path skips the rest). */
        val tagsRead = HashSet<String>()
        val embeddedCues = HashMap<String, EmbeddedCue>()
        /** `song_tag_values` written for each source this scan (cue children inherit them). */
        val tagValues = HashMap<String, List<SongTagValue>>()
    }

    private class PendingFile(
        val node: TreeNode,
        val relPath: String,
        var existing: Song?,
        val unchanged: Boolean,
        var movedFromRelPath: String? = null,
        /** BN-468: nothing is left to read of this remote file. */
        var done: Boolean = false,
    )

    /**
     * Null when the root was skipped, else the rest of the scan. For a local root everything
     * worth waiting for is in that rest; a remote one has its songs stored when this returns.
     */
    private suspend fun scanMainRoot(
        root: Root,
        session: ScanSession,
        progress: suspend (Int, Int) -> Unit,
        detailProgress: suspend (Int, Int) -> Unit,
    ): (suspend () -> Unit)? {
        val settings = session.settings
        val existingRows = songDao.getByRootForScan(root.id)
        val walk = enumerate(root, settings.filter, session, hadContent = existingRows.any { !it.missing && !it.excluded })
            ?: return null

        val byIdentity = HashMap<Pair<String, Int>, Song>()
        val byDocUri = HashMap<String, Song>()
        for (row in existingRows) {
            if (row.rootId == root.id && row.relPath != null) byIdentity[row.relPath!! to row.cueTrackNo] = row
            byDocUri[row.docUri] = row
        }
        val existingById = existingRows.associateBy { it.id }

        val rules = folderRuleDao?.let { dao -> root.rootKey?.let { dao.getByRootKey(it) } }
        val folders = FolderCache(root, folderDao.getByRoot(root.id), rules)

        // Stem-pack dirs under a MAIN tree (Artist/Album/Song/drums.flac) must never become songs.
        val stemPackDirs = detectStemPackDirs(walk.files, session.knownStemNames)
        if (stemPackDirs.isNotEmpty()) {
            Timber.i("Skipping %d stem-pack folders under MAIN root %d (not library songs)", stemPackDirs.size, root.id)
        }
        val imagesByFolder = walk.files
            .filter { ArtResolver.isImageFile(it.relPath.substringAfterLast('/')) }
            .groupBy { parentOf(it.relPath) }
        val audioFiles = walk.files.filter { isAudioFile(it.relPath) && parentOf(it.relPath) !in stemPackDirs }

        // Diff (§5 R5-10). A row whose stored normKey no longer matches the current matcher
        // settings (suffixes, lenient track numbers) is rebuilt even when size/mtime match, so a
        // matcher change is never stranded behind the quick fast path (BN-074).
        val pending = audioFiles.map { node ->
            val relPath = portableRelPath(node.relPath)
            val existing = byIdentity[relPath to 0] ?: byDocUri[node.docUri]?.takeIf { it.cueTrackNo == 0 }
            val unchanged = session.mode == ScanMode.QUICK &&
                existing != null &&
                existing.rootId == root.id &&
                existing.relPath == relPath &&
                existing.normKey == mainNormKey(node.relPath, settings) &&
                ScanDiff.isUnchanged(existing.fileSize, existing.fileMtime, node.size, node.mtime)
            PendingFile(node, relPath, existing, unchanged)
        }

        // Move detection (§5 R5-18) before anything is inserted, so a re-point never collides
        // with a freshly inserted identity (BN-044).
        val tagCache = HashMap<String, ExtractedTags?>()
        val claimed = pending.mapNotNullTo(HashSet()) { it.existing?.id }
        // Rule-excluded rows are not move candidates: their files are usually still there (R5-19).
        val vanished = existingRows.filter { it.cueTrackNo == 0 && !it.missing && !it.excluded && it.id !in claimed }
        if (vanished.isNotEmpty()) {
            val sizes = vanished.mapTo(HashSet()) { it.fileSize }
            val fresh = pending.filter { it.existing == null && it.node.size in sizes }
            val remote = PlexUris.isPlex(root.treeUri)
            for (batch in fresh.chunked(if (remote) REMOTE_READ_BATCH else 1)) tagCache += readTags(batch, session)
            val freshKeys = fresh.mapNotNull { file ->
                val tags = tagCache[file.node.docUri] ?: return@mapNotNull null
                MovePairing.Fresh(
                    relPath = file.relPath,
                    fileSize = file.node.size,
                    durationMs = tags.durationMs,
                    key = MovePairing.key(tags.title, tags.artist, file.relPath.substringAfterLast('/')),
                )
            }
            val result = MovePairing.pair(
                vanished.map {
                    MovePairing.Vanished(it.id, it.fileSize, it.durationMs, MovePairing.key(it.title, it.artist, it.fileName))
                },
                freshKeys,
            )
            val byRel = fresh.associateBy { it.relPath }
            for ((relPath, songId) in result.moves) {
                val file = byRel.getValue(relPath)
                val old = existingById.getValue(songId)
                file.existing = old
                file.movedFromRelPath = old.relPath
                session.moved++
                session.health.clear(HealthIssueType.RELINK_CANDIDATE, file.node.docUri)
            }
            for ((relPath, candidates) in result.ambiguous) {
                val file = byRel.getValue(relPath)
                session.health.flag(HealthIssueType.RELINK_CANDIDATE, file.node.docUri, file.node.relPath, root.id, candidates.first())
            }
            val stillAmbiguous = result.ambiguous.keys.mapTo(HashSet()) { byRel.getValue(it).node.docUri }
            for (issue in session.health.preexisting(HealthIssueType.RELINK_CANDIDATE, root.id)) {
                if (issue.docUri !in stillAmbiguous) session.health.clear(HealthIssueType.RELINK_CANDIDATE, issue.docUri)
            }
        } else {
            for (issue in session.health.preexisting(HealthIssueType.RELINK_CANDIDATE, root.id)) {
                session.health.clear(HealthIssueType.RELINK_CANDIDATE, issue.docUri)
            }
        }

        // Rows no file claims (and no move re-points) are certain to be marked missing at
        // reconciliation. Treat them as missing in the duplicate-main index now, so a
        // replacement with the same normKey (Song.mp3 re-encoded to Song.flac, a renamed
        // "01 Song" under lenient matching) becomes a song instead of a DUPLICATE_MAIN of a row
        // that is about to vanish (BN-074). The DB write still happens only at reconciliation.
        val reclaimed = pending.mapNotNullTo(HashSet()) { it.existing?.id }
        for (row in existingRows) {
            if (row.cueTrackNo == 0 && !row.missing && row.id !in reclaimed) session.index.setMissing(row.id, true)
        }

        // Persist, one transaction per folder (§5 R5-12 incremental commits).
        val seenIds = HashSet<Long>()
        val present = HashMap<String, Song>() // relPath → row (cueTrackNo 0) as written this scan
        // R5-19: portable relPaths dropped by the minimum-duration rule in this scan.
        val durationExcluded = HashSet<String>()
        val state = MainRootState()
        suspend fun persist(folderRelPath: String, files: List<PendingFile>, tagsFor: Map<String, ExtractedTags?>, listed: Boolean = false) =
            transactions.run {
                val folder = folders.getOrCreate(folderRelPath)
                for (file in files) {
                    persistMainFile(
                        root, file, folder, folders, tagsFor[file.node.docUri], imagesByFolder, byIdentity, session,
                        seenIds, present, durationExcluded, state, listed && !file.unchanged && file.node.docUri !in tagCache,
                    )
                }
            }

        val byFolder = pending.groupBy { parentOf(it.node.relPath) }
        val remote = PlexUris.isPlex(root.treeUri)
        if (remote) {
            var done = 0
            progress(0, pending.size)
            for ((folderRelPath, files) in byFolder) {
                val tagsFor = HashMap<String, ExtractedTags?>()
                val now = files.filter { file ->
                    val uri = file.node.docUri
                    if (file.unchanged) return@filter true
                    val tags = if (uri in tagCache) tagCache[uri] else if (file.existing == null) tagExtractor.extractListed(uri) else null
                    tagsFor[uri] = tags
                    tags != null
                }
                persist(folderRelPath, now, tagsFor, listed = true)
                for (file in now) {
                    // A new file without a row is a duplicate or too short: reading it changes nothing.
                    file.done = file.unchanged || file.node.docUri in tagCache || present[file.relPath] == null
                    if (!file.done) file.existing = present[file.relPath]
                }
                done += files.size
                progress(done, pending.size)
            }
        }

        suspend fun readAndStore() {
            if (remote) {
                val todo = byFolder.values.flatten().filter { !it.done }
                var done = 0
                if (todo.isNotEmpty()) detailProgress(0, todo.size)
                for (batch in todo.chunked(REMOTE_READ_BATCH)) {
                    val tagsFor = readTags(batch, session)
                    for ((folderRelPath, files) in batch.groupBy { parentOf(it.node.relPath) }) {
                        // The rows are in use meanwhile: keep a rating or favorite set since.
                        val rows = songDao.getByIds(files.mapNotNull { it.existing?.id }).associateBy { it.id }
                        for (file in files) file.existing = file.existing?.let { rows[it.id] ?: it }
                        persist(folderRelPath, files, tagsFor)
                    }
                    done += batch.size
                    detailProgress(done, todo.size)
                }
                return
            }
            var done = 0
            progress(0, pending.size)
            for ((folderRelPath, files) in byFolder) {
                val tagsFor = HashMap<String, ExtractedTags?>()
                for (file in files) {
                    if (file.unchanged) continue
                    val uri = file.node.docUri
                    tagsFor[uri] = if (tagCache.containsKey(uri)) tagCache[uri] else extractTags(uri, session)
                }
                persist(folderRelPath, files, tagsFor)
                done += files.size
                progress(done, pending.size)
            }
        }

        return {
            readAndStore()
            reconcileMainRoot(
                root, walk, audioFiles, existingRows, byIdentity, byDocUri, present, seenIds, durationExcluded, folders, session, state,
            )
        }
    }

    /** What follows once every file of a MAIN root is stored: cue sheets, missing files, folders. */
    private suspend fun reconcileMainRoot(
        root: Root,
        walk: TreeWalk,
        audioFiles: List<TreeNode>,
        existingRows: List<Song>,
        byIdentity: HashMap<Pair<String, Int>, Song>,
        byDocUri: Map<String, Song>,
        present: MutableMap<String, Song>,
        seenIds: MutableSet<Long>,
        durationExcluded: Set<String>,
        folders: FolderCache,
        session: ScanSession,
        state: MainRootState,
    ) {
        val settings = session.settings
        if (settings.preferCueSplit) {
            resolveCueSheets(root, walk, audioFiles, byIdentity, byDocUri, present, seenIds, session, state)
        } else {
            // R5-35: cue-split off — cue sheets are ignored and every source is one song again.
            for (song in present.values.filter { it.isCueSource }) songDao.setCueSource(song.id, false)
        }

        // Reconciliation (§5 R5-17): this root enumerated successfully, so anything it holds that
        // this scan did not see is missing — unless a scanner rule dropped it, which makes it
        // excluded instead (R5-19: hidden, absent from Health, user data kept). Rows are kept,
        // never deleted (R5-20). Rows already missing (BN-067) are reclassified too (BN-087).
        val unseen = existingRows.filter { it.id !in seenIds }
        val (ruled, gone) = unseen.partition { row ->
            val relPath = row.relPath
            relPath != null && row.rootId == root.id && (relPath in durationExcluded || walk.isRuleExcluded(relPath))
        }
        val toExclude = ruled.filter { !it.excluded }.map { it.id }
        if (toExclude.isNotEmpty()) {
            Timber.i("Marking %d songs rule-excluded under root %d", toExclude.size, root.id)
            toExclude.chunked(SQL_CHUNK).forEach { songDao.markExcluded(it) }
            session.markedExcluded += toExclude.size
        }
        ruled.forEach { session.index.setMissing(it.id, true) }
        val toMark = gone.filter { !it.missing }.map { it.id }
        if (toMark.isNotEmpty()) {
            Timber.i("Marking %d songs missing under root %d", toMark.size, root.id)
            toMark.chunked(SQL_CHUNK).forEach { songDao.markMissing(it) }
            toMark.forEach { session.index.setMissing(it, true) }
            session.markedMissing += toMark.size
        }

        pruneFolders(root, walk, folders)
        rootDao.markEnumerated(root.id, System.currentTimeMillis())
    }

    /** Tags by docUri. Files of a Plex server mostly wait for the network, so they are read side by side. */
    private suspend fun readTags(files: List<PendingFile>, session: ScanSession): Map<String, ExtractedTags?> {
        session.tagReads += files.size
        val gate = Semaphore(REMOTE_READERS)
        return coroutineScope {
            files.map { file ->
                val uri = file.node.docUri
                async(if (files.size > 1) Dispatchers.IO else EmptyCoroutineContext) {
                    gate.withPermit { uri to tagExtractor.extractForScan(uri) }
                }
            }.awaitAll().toMap()
        }
    }

    private suspend fun persistMainFile(
        root: Root,
        file: PendingFile,
        folder: Folder,
        folders: FolderCache,
        tags: ExtractedTags?,
        imagesByFolder: Map<String, List<TreeNode>>,
        byIdentity: HashMap<Pair<String, Int>, Song>,
        session: ScanSession,
        seenIds: MutableSet<Long>,
        present: MutableMap<String, Song>,
        durationExcluded: MutableSet<String>,
        state: MainRootState,
        /** [tags] come from the server's listing: the row stays due for a real read (BN-468). */
        listedOnly: Boolean,
    ) {
        val settings = session.settings
        val node = file.node
        val existing = file.existing

        if (file.unchanged && existing != null) {
            // Quick-scan fast path: no tag read, no row rebuild. Still "seen" for reconciliation,
            // and the docUri cache / missing flag are refreshed (a re-picked tree changes URIs).
            if (!settings.filter.passesMinimumDuration(existing.durationMs)) {
                durationExcluded += file.relPath
                return
            }
            var row = existing
            if (existing.docUri != node.docUri || existing.missing || existing.excluded) {
                songDao.refreshPresent(existing.id, node.docUri)
                row = existing.copy(docUri = node.docUri, missing = false, excluded = false)
                session.index.setMissing(existing.id, false)
            }
            seenIds += row.id
            present[file.relPath] = row
            return
        }

        if (tags != null && !settings.filter.passesMinimumDuration(tags.durationMs)) {
            durationExcluded += file.relPath
            return
        }
        state.tagsRead += file.relPath
        tags?.embeddedCue?.let { state.embeddedCues[file.relPath] = it }

        val folderRelPath = parentOf(node.relPath)
        val fileName = node.relPath.substringAfterLast('/')
        val relPath = file.relPath
        val normKey = mainNormKey(node.relPath, settings)

        // §5 duplicate mains: normKey collision — first root by sort order wins (roots are
        // scanned in sortOrder; within a root, first file encountered). The loser is flagged
        // for Library Health instead of becoming a second ambiguous song.
        val collision = session.index.firstPresent(normKey)
        if (collision != null && collision.id != existing?.id) {
            // If it's in a MAIN root and looks like an instrumental, try to add it as a variant
            // instead of just flagging it as a duplicate.
            if (node.relPath.lowercase().contains("instrumental")) {
                variantDao.upsert(
                    Variant(
                        songId = collision.id,
                        type = VariantType.INSTRUMENTAL,
                        docUri = node.docUri,
                        codec = tags?.codec,
                        sampleRate = tags?.sampleRate,
                        bitDepth = tags?.bitDepth,
                        durationMs = tags?.durationMs,
                        status = VariantStatus.OK,
                        rootId = root.id,
                        relPath = relPath,
                    ),
                )
                session.health.clear(HealthIssueType.DUPLICATE_MAIN, node.docUri)
                return
            }
            session.health.flag(HealthIssueType.DUPLICATE_MAIN, node.docUri, node.relPath, root.id, collision.id)
            return
        }
        session.health.clear(HealthIssueType.DUPLICATE_MAIN, node.docUri)

        val fileNameStem = fileName.substringBeforeLast('.')
        val folderSegments = folderRelPath.split('/').filter { it.isNotEmpty() }
        val mask = folders.effectiveDisabledTagFields(folder)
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
            bitDepth = tags?.bitDepth,
            bitrate = tags?.bitrate,
            channels = tags?.channels,
            rgTrackGain = tags?.replayGain?.trackGainDb,
            rgTrackPeak = tags?.replayGain?.trackPeak,
            rgAlbumGain = tags?.replayGain?.albumGainDb,
            rgAlbumPeak = tags?.replayGain?.albumPeak,
            // R128 stays on its -23 LUFS reference here; ReplayGain.resolve adds the +5 dB.
            r128TrackGain = tags?.replayGain?.r128TrackGainDb,
            r128AlbumGain = tags?.replayGain?.r128AlbumGainDb,
            // §11 [R11-28]: seeds practice BPM while practice_state.bpm is unset (BN-261).
            tagBpm = tags?.bpm,
            // Keep the hidden-source flag through the rebuild so a cue source never flickers
            // into browse between this write and the cue pass (cue-embedded-and-robustness).
            isCueSource = settings.preferCueSplit && settings.hideCueSource && existing?.isCueSource == true,
            rating = scannedRating(existing, tags),
            ratingSource = existing?.ratingSource ?: RatingSource.TAG,
            ratingUpdatedAt = existing?.ratingUpdatedAt,
            favorite = existing?.favorite ?: false,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
            artSource = artSource,
            fileMtime = node.mtime,
            // 0 never equals the file's size, so a quick scan after an interruption reads this file.
            fileSize = if (listedOnly) 0 else node.size,
            missing = false,
            rootId = root.id,
            relPath = relPath,
            cueTrackNo = 0,
        )
        val values = listValues(song, tags, mask)
        val songId = writeSong(song, existing, values)
        state.tagValues[relPath] = values
        val written = song.copy(id = songId)
        session.index.put(SongKeyRow(songId, normKey, root.id, missing = false))
        byIdentity[relPath to 0] = written

        val movedFrom = file.movedFromRelPath
        if (movedFrom != null && movedFrom != relPath) {
            // A moved cue source carries its children so their user data follows (R5-18).
            byIdentity.remove(movedFrom to 0)
            songDao.repointCueChildren(root.id, movedFrom, relPath, folder.id)
            val children = byIdentity.entries.filter { it.key.first == movedFrom && it.key.second > 0 }.toList()
            for ((key, child) in children) {
                byIdentity.remove(key)
                byIdentity[relPath to key.second] = child.copy(relPath = relPath, folderId = folder.id)
            }
            searchIndex?.upsert(children.map { it.value.id }) // the path is indexed
        }

        seenIds += songId
        present[relPath] = written
        if (tags == null) {
            // §5 decode failures: the file is still a library song (filename-derived tags)
            // so Locate/browse keep working; Health flags it until a later scan can decode.
            session.health.flag(HealthIssueType.DECODE_FAILURE, node.docUri, node.relPath, root.id, songId)
        } else {
            session.health.clear(HealthIssueType.DECODE_FAILURE, node.docUri)
        }
    }

    private fun mainNormKey(relPath: String, settings: ScanSettings): String = VariantMatching.normalizeRelPath(
        relPath,
        suffixes = settings.instrumentalSuffixes + settings.stemsSuffixes,
        stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
    )

    /**
     * BN-044: Room `@Upsert` resolves conflicts by primary key only, so an id-0 insert whose
     * (rootId, relPath, cueTrackNo) already exists is silently dropped. Callers pass the row
     * found by identity; a defensive re-lookup covers a row that appeared since the prefetch.
     */
    private suspend fun writeSong(song: Song, existing: Song?, values: List<SongTagValue>? = null): Long {
        val id = upsertSong(song, existing)
        // §4 song_tag_values follow the scalar display columns in the same transaction (R5-28).
        songTagValueDao?.replaceForSong(id, values ?: SongTagValue.fromScalars(song.copy(id = id)))
        searchIndex?.upsert(listOf(id))
        return id
    }

    /**
     * §15 R15-25 / §5 R5-31: a scan changes the rating only while it is TAG-sourced, and only
     * when the reader produced a usable value (null = no information / ignored value).
     */
    private fun scannedRating(existing: Song?, tags: ExtractedTags?): Int {
        if (existing?.ratingSource == RatingSource.USER) return existing.rating
        return tags?.rating ?: existing?.rating ?: 0
    }

    /**
     * §5 R5-28 ordered list values for `song_tag_values`. A tag-masked field (§5 tag mask)
     * follows its derived scalar: a single value, or nothing when the field is blanked.
     */
    private fun listValues(song: Song, tags: ExtractedTags?, mask: Set<TagMaskField>): List<SongTagValue> {
        fun field(masked: Boolean, scalar: String?, list: List<String>?): List<String> =
            if (masked || tags == null) listOfNotNull(scalar?.takeIf { it.isNotBlank() }) else list.orEmpty()
        val lists = listOf(
            TagValueField.ARTIST to field(TagMaskField.ARTIST in mask, song.artist, tags?.artists),
            TagValueField.ALBUM_ARTIST to field(TagMaskField.ALBUM_ARTIST in mask, song.albumArtist, tags?.albumArtists),
            TagValueField.GENRE to field(TagMaskField.GENRE in mask, song.genre, tags?.genres),
            TagValueField.COMPOSER to field(TagMaskField.COMPOSER in mask, song.composer, tags?.composers),
        )
        return lists.flatMap { (field, values) ->
            values.filter { it.isNotBlank() }.mapIndexed { ordinal, value -> SongTagValue(song.id, field, ordinal, value) }
        }
    }

    private suspend fun upsertSong(song: Song, existing: Song?): Long {
        if (existing != null) {
            songDao.upsert(song.copy(id = existing.id))
            return existing.id
        }
        val inserted = songDao.upsert(song)
        if (inserted > 0) return inserted
        val rootId = song.rootId
        val relPath = song.relPath
        val found = if (rootId != null && relPath != null) songDao.findByIdentity(rootId, relPath, song.cueTrackNo) else null
        if (found != null) {
            songDao.upsert(song.copy(id = found.id))
            return found.id
        }
        error("Song write for ${song.relPath} was dropped (BN-044)")
    }

    private suspend fun extractTags(docUri: String, session: ScanSession): ExtractedTags? {
        session.tagReads++
        return tagExtractor.extractForScan(docUri)
    }

    private suspend fun extractVariantTags(docUri: String, session: ScanSession): ExtractedTags? {
        session.tagReads++
        return tagExtractor.extractForVariantScan(docUri)
    }

    /**
     * §5 cue support (R5-34..R5-38). Sidecar `.cue` files and embedded cues (FLAC CUESHEET
     * block, then a CUESHEET tag) both become one child [Song] per TRACK with cueStartMs/
     * cueEndMs; when a source has both, the §19.1 Cue source precedence decides (default
     * sidecar) and the other source is used only when the preferred one is absent. The source
     * row is flagged [Song.isCueSource] when hide is on. A multi-FILE sidecar or an
     * unresolvable FILE goes to Health as a broken cue (R5-38).
     */
    private suspend fun resolveCueSheets(
        root: Root,
        walk: TreeWalk,
        audioFiles: List<TreeNode>,
        byIdentity: HashMap<Pair<String, Int>, Song>,
        byDocUri: Map<String, Song>,
        present: MutableMap<String, Song>,
        seenIds: MutableSet<Long>,
        session: ScanSession,
        state: MainRootState,
    ) {
        val settings = session.settings
        val audioByDir = audioFiles.groupBy { parentOf(it.relPath) }
        val audioByRelPath = audioFiles.associateBy { portableRelPath(it.relPath) }
        val hiddenSources = HashSet<Long>()

        // 1. Sidecar sheets, resolved to their source file (first sheet per source wins).
        val sidecars = LinkedHashMap<String, CueSheet>()
        val cueFiles = walk.files.filter { it.relPath.lowercase().endsWith(".cue") }
        for (cueNode in cueFiles) {
            val bytes = fileTreeSource.readBytes(cueNode.docUri) ?: continue
            val sheet = try {
                CueSheetParser.parse(CueSheetParser.decodeCueBytes(bytes))
            } catch (t: Throwable) {
                // The URI, not the relPath: LogRedaction hashes URIs, while a relPath carries folder
                // and song names into an exported log (§19.15, BN-268).
                Timber.w(t, "Broken cue: %s", cueNode.docUri)
                null
            }
            if (sheet == null || sheet.tracks.isEmpty() || sheet.fileNames.size > 1) {
                session.health.flag(HealthIssueType.BROKEN_CUE, cueNode.docUri, cueNode.relPath, root.id)
                continue
            }

            val dir = parentOf(cueNode.relPath)
            val cueName = cueNode.relPath.substringAfterLast('/')
            val referencedName = sheet.fileName ?: (cueName.substringBeforeLast('.') + ".flac")
            val siblings = audioByDir[dir].orEmpty()
            // FILE resolves only to a sibling in the cue's own folder — never an absolute path or URL.
            val sourceNode = siblings.firstOrNull { it.relPath.substringAfterLast('/').equals(referencedName, ignoreCase = true) }
                ?: siblings.firstOrNull {
                    // Fallback: same basestem as the .cue (album.cue → album.flac).
                    it.relPath.substringAfterLast('/').substringBeforeLast('.')
                        .equals(cueName.substringBeforeLast('.'), ignoreCase = true)
                }
            val sourceRelPath = sourceNode?.let { portableRelPath(it.relPath) }
            if (sourceRelPath == null || present[sourceRelPath] == null) {
                session.health.flag(HealthIssueType.BROKEN_CUE, cueNode.docUri, cueNode.relPath, root.id)
                continue
            }
            session.health.clear(HealthIssueType.BROKEN_CUE, cueNode.docUri)
            sidecars.putIfAbsent(sourceRelPath, sheet)
        }

        // 2. Choose per source: preferred kind first, the other when the preferred is absent.
        val preferEmbedded = settings.cueSourcePrecedence == CUE_SOURCE_EMBEDDED
        val withChildren = byIdentity.keys.filter { it.second > 0 }.mapTo(HashSet()) { it.first }
        val chosen = LinkedHashMap<String, CueSheet>()
        for ((relPath, song) in present.entries.toList()) {
            val sidecar = sidecars[relPath]
            if (sidecar != null && !preferEmbedded) {
                chosen[relPath] = sidecar
                continue
            }
            val embedded = embeddedSheet(relPath, song, withChildren, state, session)
            (embedded ?: sidecar)?.let { chosen[relPath] = it }
        }

        // 3. One child row per TRACK, the same generator for both kinds.
        for ((sourceRelPath, sheet) in chosen) {
            val sourceNode = audioByRelPath[sourceRelPath] ?: continue
            val sourceSong = present[sourceRelPath] ?: continue
            writeCueChildren(
                root, sourceNode, sourceRelPath, sourceSong, sheet, byIdentity, byDocUri, present, seenIds, session, state,
            )
            if (settings.hideCueSource) hiddenSources += sourceSong.id
        }
        // A source whose sheet vanished (or broke) is a plain song again.
        for (song in present.values) {
            if (song.isCueSource && song.id !in hiddenSources) songDao.setCueSource(song.id, false)
        }
    }

    /**
     * The embedded cue of [relPath] as a [CueSheet]. A file whose tags this scan did not read
     * (QUICK fast path) is re-read only when it already has cue children — otherwise those rows
     * would go missing at reconciliation — so unchanged non-cue files cost nothing.
     */
    private suspend fun embeddedSheet(
        relPath: String,
        song: Song,
        withChildren: Set<String>,
        state: MainRootState,
        session: ScanSession,
    ): CueSheet? {
        val cue = if (relPath in state.tagsRead) {
            state.embeddedCues[relPath]
        } else {
            if (relPath !in withChildren) return null
            extractTags(song.docUri, session)?.embeddedCue
        }
        return EmbeddedCueSheets.toCueSheet(cue)
    }

    private suspend fun writeCueChildren(
        root: Root,
        sourceNode: TreeNode,
        sourceRelPath: String,
        sourceSong: Song,
        sheet: CueSheet,
        byIdentity: HashMap<Pair<String, Int>, Song>,
        byDocUri: Map<String, Song>,
        present: MutableMap<String, Song>,
        seenIds: MutableSet<Long>,
        session: ScanSession,
        state: MainRootState,
    ) {
        val settings = session.settings
        val sourceDuration = sourceSong.durationMs
        val tracksWithEnds = sheet.tracks.map { track ->
            track.copy(endMs = track.endMs ?: sourceDuration.takeIf { it > 0 })
        }
        // Children inherit the source's list values (R5-37: TRACK, then cue-global, then file tags).
        val sourceValues = state.tagValues[sourceRelPath]
            ?: songTagValueDao?.getForSong(sourceSong.id)
            ?: SongTagValue.fromScalars(sourceSong)
        transactions.run {
            for (track in tracksWithEnds) {
                val childDocUri = "${sourceSong.docUri}#cue=${track.number}"
                val existing = byIdentity[sourceRelPath to track.number] ?: byDocUri[childDocUri]?.takeIf { it.cueTrackNo == track.number }
                val endMs = track.endMs
                val durationMs = if (endMs != null && endMs > track.startMs) endMs - track.startMs else 0L
                val normKey = cueChildNormKey(sourceSong.normKey, track.number)
                val child = Song(
                    id = existing?.id ?: 0,
                    folderId = sourceSong.folderId,
                    normKey = normKey,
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
                    // The image's gains describe the whole album image (BN-097).
                    rgTrackGain = sourceSong.rgTrackGain,
                    rgTrackPeak = sourceSong.rgTrackPeak,
                    rgAlbumGain = sourceSong.rgAlbumGain ?: sourceSong.rgTrackGain,
                    rgAlbumPeak = sourceSong.rgAlbumPeak ?: sourceSong.rgTrackPeak,
                    r128TrackGain = sourceSong.r128TrackGain,
                    r128AlbumGain = sourceSong.r128AlbumGain ?: sourceSong.r128TrackGain,
                    tagBpm = sourceSong.tagBpm,
                    isCueChild = true,
                    isCueSource = false,
                    cueSourceSongId = sourceSong.id,
                    cueStartMs = track.startMs,
                    cueEndMs = track.endMs,
                    artSource = sourceSong.artSource,
                    rating = existing?.rating ?: 0,
                    ratingSource = existing?.ratingSource ?: RatingSource.TAG,
                    ratingUpdatedAt = existing?.ratingUpdatedAt,
                    favorite = existing?.favorite ?: false,
                    addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                    fileMtime = sourceNode.mtime,
                    fileSize = sourceNode.size,
                    missing = false,
                    rootId = root.id,
                    relPath = sourceRelPath,
                    cueTrackNo = track.number,
                )
                val performer = track.performer
                val childValues = if (performer == null) {
                    sourceValues
                } else {
                    sourceValues.filter { it.field != TagValueField.ARTIST } +
                        SongTagValue(0, TagValueField.ARTIST, 0, performer)
                }
                val id = writeSong(child, existing, childValues.map { it.copy(songId = 0) })
                byIdentity[sourceRelPath to track.number] = child.copy(id = id)
                session.index.put(SongKeyRow(id, normKey, root.id, missing = false))
                seenIds += id
            }

            // Hide the continuous source file when the setting is on (default).
            if (sourceSong.isCueSource != settings.hideCueSource) {
                songDao.setCueSource(sourceSong.id, settings.hideCueSource)
                present[sourceRelPath] = sourceSong.copy(isCueSource = settings.hideCueSource)
            }
        }
    }

    /**
     * §4 folders are scanner-maintained and regenerable (folder-row-reconciliation): after a
     * successful walk, drop rows for directories that no longer exist (or are newly excluded)
     * unless they still hold songs (missing ones included, so Locate/history keep working) or
     * carry folder rules (flags, tag mask, compilation mode) — those are kept and hidden by
     * browse when empty. Ancestors of every kept row are kept so parentId chains stay whole.
     */
    private suspend fun pruneFolders(root: Root, walk: TreeWalk, folders: FolderCache) {
        val all = folders.all()
        if (all.isEmpty()) return
        val keepPaths = HashSet<String>()
        keepPaths += ""
        walk.directories.forEach { keepPaths += it.relPath }
        val withSongs = songDao.folderIdsInRoot(root.id).toHashSet()
        val byId = all.associateBy { it.id }
        val keepIds = HashSet<Long>()
        for (folder in all) {
            val keep = folder.relPath in keepPaths || folder.id in withSongs || folder.carriesRules()
            if (!keep) continue
            var cursor: Folder? = folder
            while (cursor != null && keepIds.add(cursor.id)) cursor = cursor.parentId?.let(byId::get)
        }
        val drop = all.filter { it.id !in keepIds }.map { it.id }
        if (drop.isNotEmpty()) {
            Timber.i("Pruning %d stale folder rows under root %d", drop.size, root.id)
            drop.chunked(SQL_CHUNK).forEach { folderDao.deleteByIds(it) }
        }
    }

    private fun Folder.carriesRules(): Boolean =
        flags != 0 || flagsRecursive != 0 || disabledTagFields.isNotEmpty() || compilationMode != CompilationMode.AUTO

    /** §6: global pair matches any main; per-root mapping only matches the pinned MAIN tree. */
    private fun resolveMainSongId(
        normKey: String,
        variantRoot: Root,
        existingSongId: Long?,
        session: ScanSession,
    ): Long? {
        val index = session.index
        if (VariantMapping.isPerRoot(session.settings.variantMapping)) {
            val mapped = variantRoot.mappedMainRootId ?: return null
            index.firstInRoot(normKey, mapped)?.let { return it.id }
            return existingSongId?.takeIf { index.get(it)?.rootId == mapped }
        }
        return index.first(normKey)?.id ?: existingSongId?.takeIf { index.get(it) != null }
    }

    /**
     * BN-463: second chance for variant files and stem folders whose normKey equals no main's
     * ([LooseVariantMatcher]). [files] maps docUri to normKey, of which the ones without an exact
     * match are tried; the result maps docUri to song. A song that has an exact match, or a variant
     * from another root ([taken]), is never offered, and neither is one that two files want.
     */
    private fun looseMatches(
        files: Map<String, String>,
        taken: Set<Long>,
        type: HealthIssueType,
        variantRoot: Root,
        session: ScanSession,
    ): Map<String, Long> {
        val tried = files.filterKeys { !session.health.isIgnored(type, it) }
        if (tried.isEmpty()) return emptyMap()
        val perRoot = VariantMapping.isPerRoot(session.settings.variantMapping)
        if (perRoot && variantRoot.mappedMainRootId == null) return emptyMap()
        val matcher = LooseVariantMatcher(session.index.present(variantRoot.mappedMainRootId.takeIf { perRoot }))
        val found = tried.mapNotNull { (docUri, normKey) ->
            matcher.match(normKey)?.takeIf { it !in taken }?.let { docUri to it }
        }
        val claims = found.groupingBy { it.second }.eachCount()
        return found.filter { claims[it.second] == 1 }.toMap()
    }

    /** Songs only come from MAIN: hide song rows still hanging off a retyped (non-MAIN) root. */
    private suspend fun hideStraySongs(root: Root, session: ScanSession) {
        val stray = songDao.getByRootForScan(root.id).filter { !it.missing }
        if (stray.isEmpty()) return
        Timber.i("Hiding %d non-canonical songs under %s root %d", stray.size, root.type, root.id)
        stray.map { it.id }.chunked(SQL_CHUNK).forEach { songDao.markMissing(it) }
        stray.forEach { session.index.setMissing(it.id, true) }
    }

    private suspend fun scanInstrumentalRoot(
        root: Root,
        session: ScanSession,
        progress: suspend (Int, Int) -> Unit,
    ): Boolean {
        val settings = session.settings
        val allVariants = variantDao.getAll()
        val existingVariants = allVariants.filter { it.rootId == root.id }
        val walk = enumerate(root, settings.filter, session, hadContent = existingVariants.isNotEmpty()) ?: return false
        hideStraySongs(root, session)

        val byRelPath = existingVariants.filter { it.relPath != null }.associateBy { it.relPath!! }
        val byDocUri = existingVariants.associateBy { it.docUri }
        val audioFiles = walk.files.filter { isAudioFile(it.relPath) }
        fun existingFor(node: TreeNode) = byRelPath[portableRelPath(node.relPath)] ?: byDocUri[node.docUri]
        val normKeys = audioFiles.associate { node ->
            node.docUri to VariantMatching.normalizeRelPath(
                node.relPath,
                settings.instrumentalSuffixes,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
            )
        }
        val mainIds = HashMap<String, Long>()
        for (node in audioFiles) {
            resolveMainSongId(normKeys.getValue(node.docUri), root, existingFor(node)?.songId, session)?.let { mainIds[node.docUri] = it }
        }
        val taken = mainIds.values.toHashSet()
        allVariants.filter { it.type == VariantType.INSTRUMENTAL && it.rootId != root.id }.mapTo(taken) { it.songId }
        mainIds += looseMatches(normKeys - mainIds.keys, taken, HealthIssueType.ORPHAN_INSTRUMENTAL, root, session)
        progress(0, audioFiles.size)
        audioFiles.chunked(64).forEachIndexed { chunkIndex, chunk ->
            val prepared = chunk.map { node ->
                val relPath = portableRelPath(node.relPath)
                val existing = existingFor(node)
                val mainId = mainIds[node.docUri]
                // §5 R5-10 quick diff (BN-069): same docUri, a known duration, and — once recorded
                // — the same (size, mtime). A pre-v11 row without a stat keeps the old rule and has
                // its stat recorded below without a tag read.
                val skip = mainId != null && session.mode == ScanMode.QUICK && existing != null &&
                    existing.songId == mainId && existing.docUri == node.docUri && existing.durationMs != null &&
                    existing.statUnchanged(node)
                val tags = if (mainId == null || skip) null else extractVariantTags(node.docUri, session)
                InstrumentalFile(node, relPath, mainId, existing, skip, tags)
            }
            transactions.run {
                for (file in prepared) {
                    val node = file.node
                    if (file.mainId == null) {
                        // §5/§6: orphans go to Library Health, never into the library.
                        session.health.flag(HealthIssueType.ORPHAN_INSTRUMENTAL, node.docUri, node.relPath, root.id)
                        continue
                    }
                    // Matched (possibly after its main appeared on a later scan): clear any orphan flag.
                    session.health.clear(HealthIssueType.ORPHAN_INSTRUMENTAL, node.docUri)
                    if (file.skip) {
                        val old = file.existing
                        if (old != null && (old.fileSize == null || old.fileMtime == null)) {
                            variantDao.setFileStat(old.songId, old.type, node.size, node.mtime)
                        }
                        continue
                    }
                    val duration = file.tags?.durationMs
                    if (duration != null && !settings.filter.passesMinimumDuration(duration)) continue
                    variantDao.upsert(
                        Variant(
                            songId = file.mainId,
                            type = VariantType.INSTRUMENTAL,
                            docUri = node.docUri,
                            codec = file.tags?.codec,
                            sampleRate = file.tags?.sampleRate,
                            bitDepth = file.tags?.bitDepth,
                            durationMs = duration,
                            status = VariantStatus.OK,
                            rootId = root.id,
                            relPath = file.relPath,
                            fileSize = node.size,
                            fileMtime = node.mtime,
                        ),
                    )
                }
            }
            progress(minOf((chunkIndex + 1) * 64, audioFiles.size), audioFiles.size)
        }
        rootDao.markEnumerated(root.id, System.currentTimeMillis())
        return true
    }

    private class InstrumentalFile(
        val node: TreeNode,
        val relPath: String,
        val mainId: Long?,
        val existing: Variant?,
        val skip: Boolean,
        val tags: ExtractedTags?,
    )

    private suspend fun scanStemsRoot(
        root: Root,
        session: ScanSession,
        progress: suspend (Int, Int) -> Unit,
    ): Boolean {
        val settings = session.settings
        val allSets = stemSetDao.getAll()
        val walk = enumerate(root, settings.stemsFilter, session, hadContent = allSets.any { it.rootId == root.id }) ?: return false
        hideStraySongs(root, session)

        val setsBySong = allSets.associateBy { it.songId }
        val setsByDirDocUri = allSets.associateBy { it.dirDocUri }
        val stemsBySet = stemDao.getAll().groupBy { it.stemSetId }
        val filesByDir = walk.files.filter { isAudioFile(it.relPath) }.groupBy { parentOf(it.relPath) }
        val dirs = walk.directories
        // stripLastSegmentExtension = false: a directory has no real extension to strip (see
        // VariantMatching.normalizeRelPath kdoc).
        val normKeys = dirs.filter { !filesByDir[it.relPath].isNullOrEmpty() }.associate { dir ->
            dir.docUri to VariantMatching.normalizeRelPath(
                dir.relPath,
                settings.stemsSuffixes,
                stripLeadingTrackNumber = settings.lenientLeadingTrackNumbers,
                stripLastSegmentExtension = false,
            )
        }
        val mainIds = HashMap<String, Long>()
        for ((docUri, normKey) in normKeys) {
            resolveMainSongId(normKey, root, setsByDirDocUri[docUri]?.songId, session)?.let { mainIds[docUri] = it }
        }
        val taken = mainIds.values.toHashSet()
        allSets.filter { it.rootId != root.id }.mapTo(taken) { it.songId }
        mainIds += looseMatches(normKeys - mainIds.keys, taken, HealthIssueType.ORPHAN_STEM_SET, root, session)
        progress(0, dirs.size)

        dirs.forEachIndexed { dirIndex, dirNode ->
            // Only directories that directly contain audio are stem-set candidates — an
            // artist/album-level directory in the stems tree is structure, not an orphan.
            val stemFiles = filesByDir[dirNode.relPath].orEmpty()
            if (stemFiles.isEmpty()) return@forEachIndexed

            val mainId = mainIds[dirNode.docUri]
            if (mainId == null) {
                transactions.run {
                    // Unmatched-stem flags only apply inside a matched set (§5).
                    for (file in stemFiles) session.health.clear(HealthIssueType.UNMATCHED_STEM_FILE, file.docUri)
                    session.health.flag(HealthIssueType.ORPHAN_STEM_SET, dirNode.docUri, dirNode.relPath, root.id)
                }
                return@forEachIndexed
            }

            val candidates = stemFiles.map { file ->
                val fileStem = file.relPath.substringAfterLast('/').substringBeforeLast('.')
                // Preferred: drums.flac → "drums"; legacy: "… (Bass)" → "Bass".
                val rawName = VariantMatching.resolveStemRawName(fileStem)
                val canonical = resolveCanonicalStemName(rawName, session.registry)
                Triple(file, rawName, canonical)
            }
            // §5 unmatched stem files: name collisions inside a matched set. First file by
            // walk order wins the stem slot; later files that resolve to the same identity
            // (canonical, else raw, case-insensitive) are Health-flagged and not mixed.
            val groups = candidates.groupBy { (_, raw, canonical) -> (canonical ?: raw).lowercase() }.values
            val winners = groups.map { it.first() }
            val losers = groups.flatMap { it.drop(1) }

            val existingSet = setsBySong[mainId]
            val existingStems = existingSet?.let { stemsBySet[it.id] }.orEmpty()
            val winnerNodes = winners.associate { portableRelPath(it.first.relPath) to it.first }
            val unchanged = session.mode == ScanMode.QUICK &&
                existingSet != null &&
                existingSet.dirDocUri == dirNode.docUri &&
                existingStems.size == winners.size &&
                existingStems.all { stem ->
                    val node = stem.relPath?.let(winnerNodes::get)
                    node != null && stem.durationMs != null && stem.statUnchanged(node)
                }
            val durations = if (unchanged) {
                emptyMap()
            } else {
                winners.associate { (file, _, _) -> file.docUri to extractVariantTags(file.docUri, session)?.durationMs }
            }

            transactions.run {
                session.health.clear(HealthIssueType.ORPHAN_STEM_SET, dirNode.docUri)
                for ((file, _, _) in losers) {
                    session.health.flag(HealthIssueType.UNMATCHED_STEM_FILE, file.docUri, file.relPath, root.id, mainId)
                }
                for ((file, _, _) in winners) session.health.clear(HealthIssueType.UNMATCHED_STEM_FILE, file.docUri)
                if (unchanged) {
                    // Pre-v11 stems get their quick-diff stat recorded without a tag read (BN-069).
                    for (stem in existingStems) {
                        if (stem.fileSize != null && stem.fileMtime != null) continue
                        val node = stem.relPath?.let(winnerNodes::get) ?: continue
                        stemDao.setFileStat(stem.id, node.size, node.mtime)
                    }
                    return@run
                }

                val stemSetId = stemSetDao.upsert(
                    StemSet(
                        id = existingSet?.id ?: 0,
                        songId = mainId,
                        dirDocUri = dirNode.docUri,
                        dirRelPath = dirNode.relPath,
                        rootId = root.id,
                    ),
                ).let { if (existingSet != null) existingSet.id else it }
                val stems = winners.mapIndexed { index, (file, rawName, canonical) ->
                    Stem(
                        stemSetId = stemSetId,
                        rawName = rawName,
                        canonicalName = canonical,
                        docUri = file.docUri,
                        durationMs = durations[file.docUri],
                        fileOrder = index,
                        relPath = portableRelPath(file.relPath),
                        fileSize = file.size,
                        fileMtime = file.mtime,
                    )
                }
                stemDao.deleteByStemSet(stemSetId)
                stemDao.upsertAll(stems)
            }
            progress(dirIndex + 1, dirs.size)
        }
        rootDao.markEnumerated(root.id, System.currentTimeMillis())
        return true
    }

    /** §5 R5-10: unchanged by (size, mtime); a row with no recorded stat (pre-v11) passes. */
    private fun Variant.statUnchanged(node: TreeNode): Boolean {
        val size = fileSize ?: return true
        val mtime = fileMtime ?: return true
        return ScanDiff.isUnchanged(size, mtime, node.size, node.mtime)
    }

    private fun Stem.statUnchanged(node: TreeNode): Boolean {
        val size = fileSize ?: return true
        val mtime = fileMtime ?: return true
        return ScanDiff.isUnchanged(size, mtime, node.size, node.mtime)
    }

    private fun resolveCanonicalStemName(name: String, registry: List<StemRegistryEntry>): String? =
        registry.firstOrNull { entry ->
            entry.canonicalName.equals(name, ignoreCase = true) || entry.aliases.any { it.equals(name, ignoreCase = true) }
        }?.canonicalName

    /**
     * Parent-directory paths (relPath) that look like stem packs — audio files inside are
     * not canonical songs when discovered under a MAIN root.
     */
    private fun detectStemPackDirs(files: List<TreeNode>, knownStemNames: Set<String>): Set<String> {
        val byParent = files.filter { isAudioFile(it.relPath) }.groupBy { parentOf(it.relPath) }
        return byParent.filter { (_, group) ->
            val stems = group.map { it.relPath.substringAfterLast('/').substringBeforeLast('.') }
            StemPackDetector.isStemPackDirectory(stems, knownStemNames)
        }.keys.toSet()
    }

    /** One root's folder rows, keyed by relPath and id; created on demand (no per-file lookups). */
    private inner class FolderCache(root: Root, rows: List<Folder>, rules: List<FolderRule>? = null) {
        private val rootId = root.id
        private val byRelPath = rows.associateByTo(HashMap()) { it.relPath }
        private val byId = rows.associateByTo(HashMap()) { it.id }

        /** §4 folder_rules by relPath: a regenerated folder row starts with its stored rule (BN-090). */
        private val rulesByRelPath = rules.orEmpty().associateBy { it.relPath }

        fun all(): List<Folder> = byId.values.toList()

        suspend fun getOrCreate(relPath: String): Folder {
            byRelPath[relPath]?.let { return it }
            val parentRelPath = parentOf(relPath)
            val parent = if (relPath.isNotEmpty() && parentRelPath != relPath) getOrCreate(parentRelPath) else null
            val rule = rulesByRelPath[relPath]
            val folder = Folder(
                rootId = rootId,
                relPath = relPath,
                parentId = parent?.id,
                flags = rule?.flags ?: 0,
                flagsRecursive = rule?.flagsRecursive ?: 0,
                disabledTagFields = TagMaskJson.decode(rule?.tagMask),
                compilationMode = rule?.compilationMode ?: CompilationMode.AUTO,
            ).let { it.copy(effectiveFlags = EffectiveFlags.resolve(it.toFlagNode()) { id -> byId[id]?.toFlagNode() }) }
            val inserted = folderDao.upsert(folder)
            val id = if (inserted > 0) inserted else folderDao.findByRelPath(rootId, relPath)?.id ?: inserted
            val created = folder.copy(id = id)
            byRelPath[relPath] = created
            byId[id] = created
            return created
        }

        /**
         * Union of [folder]'s own §5 tag mask with every ancestor's — a tag mask set on an album
         * or artist folder is meant to describe every track underneath it, so unlike FolderFlag
         * (which needs an explicit per-flag recursive bit), the tag mask is unconditionally
         * cumulative. The visited set guards against a cyclic parentId chain.
         */
        fun effectiveDisabledTagFields(folder: Folder): Set<TagMaskField> {
            val result = folder.disabledTagFields.toMutableSet()
            val visited = mutableSetOf(folder.id)
            var parent = folder.parentId?.let(byId::get)
            while (parent != null && visited.add(parent.id)) {
                result += parent.disabledTagFields
                parent = parent.parentId?.let(byId::get)
            }
            return result
        }
    }
}
