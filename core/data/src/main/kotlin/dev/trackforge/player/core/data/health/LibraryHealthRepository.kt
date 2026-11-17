package dev.trackforge.player.core.data.health

import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.portableRelPath
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §5 Library Health surface. Issue rows come from the scanner; missing-files and no-art
 * buckets derive from songs.missing / songs.artSource so they cannot disagree with the scan.
 * Locate re-points a missing song at a new SAF document; Rebind attaches an orphan to a chosen main.
 */
interface LibraryHealthRepository {
    fun observeIssues(): Flow<List<LibraryHealthIssue>>
    fun observeMissingSongs(): Flow<List<Song>>
    fun observeNoArtSongs(): Flow<List<Song>>
    suspend fun ignoreIssue(issueId: Long)
    suspend fun locateSong(songId: Long, docUri: String, fileName: String)
    suspend fun rebindOrphan(issueId: Long, songId: Long)
}

@Singleton
class DefaultLibraryHealthRepository @Inject constructor(
    private val libraryHealthDao: LibraryHealthDao,
    private val songDao: SongDao,
    private val variantDao: VariantDao,
    private val stemSetDao: StemSetDao,
    private val stemDao: StemDao,
    private val stemRegistryDao: StemRegistryDao,
    private val fileTreeSource: FileTreeSource,
) : LibraryHealthRepository {
    override fun observeIssues(): Flow<List<LibraryHealthIssue>> = libraryHealthDao.observeActive()
    override fun observeMissingSongs(): Flow<List<Song>> = songDao.observeMissing()
    override fun observeNoArtSongs(): Flow<List<Song>> = songDao.observeNoArt()
    override suspend fun ignoreIssue(issueId: Long) = libraryHealthDao.ignore(issueId)

    override suspend fun locateSong(songId: Long, docUri: String, fileName: String) {
        val song = songDao.getById(songId) ?: return
        songDao.upsert(
            song.copy(
                docUri = docUri,
                fileName = fileName.ifBlank { song.fileName },
                missing = false,
            ),
        )
    }

    override suspend fun rebindOrphan(issueId: Long, songId: Long) {
        val issue = libraryHealthDao.getById(issueId) ?: return
        if (songDao.getById(songId) == null) return
        when (issue.type) {
            HealthIssueType.ORPHAN_INSTRUMENTAL -> {
                variantDao.upsert(
                    Variant(
                        songId = songId,
                        type = VariantType.INSTRUMENTAL,
                        docUri = issue.docUri,
                        status = VariantStatus.OK,
                        rootId = issue.rootId,
                        relPath = portableRelPath(issue.relPath),
                    ),
                )
            }
            HealthIssueType.ORPHAN_STEM_SET -> rebindStemSet(issue, songId)
            else -> return
        }
        libraryHealthDao.deleteByTypeAndDocUri(issue.type, issue.docUri)
    }

    private suspend fun rebindStemSet(issue: LibraryHealthIssue, songId: Long) {
        val existing = stemSetDao.getBySong(songId)
        val stemSetId = stemSetDao.upsert(
            StemSet(
                id = existing?.id ?: 0,
                songId = songId,
                dirDocUri = issue.docUri,
                dirRelPath = issue.relPath,
                rootId = issue.rootId,
            ),
        )
        val registry = stemRegistryDao.observeAll().first()
        val children = fileTreeSource.listChildren(issue.docUri)
        val candidates = children
            .filter { !it.isDirectory && isAudioFile(it.name) }
            .map { file ->
                val rawName = VariantMatching.resolveStemRawName(file.name.substringBeforeLast('.'))
                val canonical = registry.firstOrNull { entry ->
                    entry.canonicalName.equals(rawName, ignoreCase = true) ||
                        entry.aliases.any { it.equals(rawName, ignoreCase = true) }
                }?.canonicalName
                Triple(file, rawName, canonical)
            }
        val winners = mutableListOf<Triple<FileTreeEntry, String, String?>>()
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
                        relPath = "${issue.relPath}/${file.name}",
                        rootId = issue.rootId,
                        songId = songId,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
        for ((file, _, _) in winners) {
            libraryHealthDao.deleteByTypeAndDocUri(HealthIssueType.UNMATCHED_STEM_FILE, file.docUri)
        }
        val stems = winners.mapIndexed { index, (file, rawName, canonical) ->
            Stem(
                stemSetId = stemSetId,
                rawName = rawName,
                canonicalName = canonical,
                docUri = file.docUri,
                fileOrder = index,
                relPath = portableRelPath("${issue.relPath}/${file.name}"),
            )
        }
        stemDao.deleteByStemSet(stemSetId)
        if (stems.isNotEmpty()) stemDao.upsertAll(stems)
    }
}

private val AUDIO_EXTENSIONS = setOf(
    "flac", "m4a", "alac", "wav", "wave", "aiff", "aif",
    "mp3", "aac", "ogg", "oga", "opus", "wv", "ape",
    "dsf", "dff",
)

private fun isAudioFile(name: String): Boolean =
    name.substringAfterLast('.', missingDelimiterValue = "").lowercase() in AUDIO_EXTENSIONS
