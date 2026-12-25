package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.data.waveform.WaveformPregenerator
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.settings.SettingsRepository

/** Tags for a test file; every field but duration/title/artist left empty. */
internal fun tags(
    title: String? = null,
    artist: String? = null,
    durationMs: Long = 180_000,
    album: String? = null,
) = ExtractedTags(
    title = title,
    artist = artist,
    albumArtist = null,
    album = album,
    trackNo = null,
    trackTotal = null,
    discNo = null,
    year = null,
    genre = null,
    composer = null,
    comment = null,
    durationMs = durationMs,
    codec = "flac",
    sampleRate = 44_100,
    bitrate = null,
    channels = 2,
)

/** Per-docUri tags (default for unknown URIs), counting every read. */
internal class CountingTagExtractor(
    private val byDocUri: Map<String, ExtractedTags?> = emptyMap(),
    private val default: ExtractedTags? = tags(),
) : TagExtractor {
    val reads: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    override suspend fun extract(docUri: String): ExtractedTags? {
        reads += docUri
        return if (byDocUri.containsKey(docUri)) byDocUri[docUri] else default
    }
}

/** Root access whose answer per root id can be changed between scans. */
internal class FakeRootAccess(
    var byRootId: Map<Long, RootAvailability> = emptyMap(),
    /** Roots whose tree-root document query succeeds ([RootAccess.probe]). */
    var readable: Set<Long> = emptySet(),
) : RootAccess {
    val probed = mutableListOf<Long>()
    override suspend fun check(root: Root): RootAvailability = byRootId[root.id] ?: RootAvailability.OK
    override suspend fun probe(root: Root): Boolean {
        probed += root.id
        return root.id in readable
    }
}

/** A real-Room [FolderScanner] over [tree] — the shape every scanner test needs. */
internal fun AppDatabase.scanner(
    tree: FileTreeSource,
    tagExtractor: TagExtractor = NullTagExtractor(),
    settings: SettingsRepository = fakeSettingsRepository(),
    rootAccess: RootAccess = RootAccess.AlwaysAvailable,
    transactions: ScanTransactionRunner = ScanTransactionRunner.Direct,
    waveformPregenerator: WaveformPregenerator = WaveformPregenerator { },
    songDao: dev.trackforge.player.core.database.dao.SongDao = songDao(),
) = FolderScanner(
    fileTreeSource = tree,
    tagExtractor = tagExtractor,
    rootDao = rootDao(),
    folderDao = folderDao(),
    songDao = songDao,
    variantDao = variantDao(),
    stemSetDao = stemSetDao(),
    stemDao = stemDao(),
    stemRegistryDao = stemRegistryDao(),
    settingsRepository = settings,
    libraryHealthDao = libraryHealthDao(),
    waveformPregenerator = waveformPregenerator,
    rootAccess = rootAccess,
    transactions = transactions,
    songTagValueDao = songTagValueDao(),
    folderRuleDao = folderRuleDao(),
)
