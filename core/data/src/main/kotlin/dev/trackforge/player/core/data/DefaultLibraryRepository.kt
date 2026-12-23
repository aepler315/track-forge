package dev.trackforge.player.core.data

import dev.trackforge.player.core.common.SongRating
import dev.trackforge.player.core.data.browse.SongDelete
import dev.trackforge.player.core.data.playback.MissingVariant
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.DefaultStemProfiles
import dev.trackforge.player.core.database.dao.SavedMixDao
import dev.trackforge.player.core.database.dao.StemProfileDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.CompilationMode
import dev.trackforge.player.core.model.FolderRule
import dev.trackforge.player.core.model.TagMaskJson
import dev.trackforge.player.core.database.dao.FolderRuleDao
import dev.trackforge.player.core.database.dao.SongTagValueDao
import dev.trackforge.player.core.data.scan.RootAccess
import dev.trackforge.player.core.data.search.SearchIndexMaintainer
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootKeys
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onStart
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultLibraryRepository @Inject constructor(
    private val rootDao: RootDao,
    private val folderDao: FolderDao,
    private val songDao: SongDao,
    private val variantDao: VariantDao,
    private val stemSetDao: StemSetDao,
    private val stemDao: StemDao,
    private val stemRegistryDao: StemRegistryDao,
    private val savedMixDao: SavedMixDao,
    private val stemProfileDao: StemProfileDao,
    private val fileTreeSource: FileTreeSource,
    /** Releases the persisted tree grant on Remove (§5 R5-21, BN-066). */
    private val rootAccess: RootAccess = RootAccess.AlwaysAvailable,
    /** §4 folder_rules: every folder-rule edit is written through (null in fake-DAO tests). */
    private val folderRuleDao: FolderRuleDao? = null,
    /** §4 song_tag_values have no foreign key: purged songs drop their rows here (null in tests). */
    private val songTagValueDao: SongTagValueDao? = null,
    private val searchIndex: SearchIndexMaintainer? = null,
) : LibraryRepository {
    override fun observeRoots(): Flow<List<Root>> = rootDao.observeAll()
    override fun observeFoldersInRoot(rootId: Long): Flow<List<Folder>> = folderDao.observeByRoot(rootId)
    override fun observeAllFolders(): Flow<List<Folder>> = folderDao.observeAll()
    override fun observeAllSongs(): Flow<List<Song>> = songDao.observeAll()
    override fun observeSongsInFolder(folderId: Long): Flow<List<Song>> = songDao.observeByFolder(folderId)
    override fun observeVariants(songId: Long): Flow<List<Variant>> = variantDao.observeBySong(songId)
    override fun observeStemSet(songId: Long): Flow<StemSet?> = stemSetDao.observeBySong(songId)
    override fun observeStems(stemSetId: Long): Flow<List<Stem>> = stemDao.observeByStemSet(stemSetId)
    override fun observeStemRegistry(): Flow<List<StemRegistryEntry>> = stemRegistryDao.observeAll()

    override fun observeSavedMix(songId: Long): Flow<SavedMix?> = savedMixDao.observe(songId)

    override fun observeStemProfiles(): Flow<List<StemProfile>> =
        stemProfileDao.observeAll().onStart { ensureStemProfiles() }

    override suspend fun saveMix(mix: SavedMix) = savedMixDao.upsert(mix)

    override suspend fun deleteMix(songId: Long) = savedMixDao.delete(songId)

    override suspend fun upsertStemProfile(profile: StemProfile): Long = stemProfileDao.upsert(profile)

    override suspend fun deleteStemProfile(id: Long) = stemProfileDao.delete(id)

    /**
     * Inserts a new root or updates an existing one (by id). A new root is keyed by its §4
     * rootKey; re-adding a tree whose rootKey already exists re-enables that row instead of
     * inserting a duplicate, so the tree's folders, rules and song identities carry over. The
     * existing row keeps its type: retyping is an explicit edit (MusicRoots.setType), because a
     * MAIN tree silently becoming INSTRUMENTAL would hide every song under it on the next scan.
     * Updates keep whatever rootKey the row already has.
     */
    override suspend fun addRoot(root: Root): Long {
        if (root.id != 0L) return rootDao.upsert(root)
        val identity = if (root.rootKey == null) RootKeys.derive(root.treeUri) else null
        val keyed = identity?.let { root.copy(rootKey = it.rootKey, volumeUuid = root.volumeUuid ?: it.volumeUuid) }
            ?: root
        val existing = keyed.rootKey?.let { rootDao.findByRootKey(it) }
        if (existing != null) {
            rootDao.upsert(
                existing.copy(
                    treeUri = keyed.treeUri,
                    enabled = true,
                    removed = false,
                    availability = RootAvailability.OK,
                ),
            )
            return existing.id
        }
        return rootDao.upsert(keyed)
    }

    override suspend fun removeRoot(rootId: Long) {
        // Soft-disable (§5 R5-21): SONG_ROOT_ENABLED hides the rows; nothing is deleted and the
        // per-root variant mapping is kept. `removed` hides the row from Music roots, and the
        // persisted grant is released (re-adding the tree re-grants it and clears `removed`).
        val root = rootDao.getById(rootId) ?: return
        rootDao.markRemoved(rootId)
        // A tree registered twice (another live row on the same URI) keeps its grant.
        val shared = rootDao.getAll().any { it.id != rootId && !it.removed && it.treeUri == root.treeUri }
        if (!shared) rootAccess.release(root.treeUri)
    }

    override suspend fun rebindRoot(rootId: Long, treeUri: String): Boolean {
        val root = rootDao.getById(rootId) ?: return false
        val identity = RootKeys.derive(treeUri)
        val owner = identity?.rootKey?.let { rootDao.findByRootKey(it) }
        if (owner != null && owner.id != rootId) return false
        rootDao.upsert(
            root.copy(
                treeUri = treeUri,
                rootKey = identity?.rootKey ?: root.rootKey,
                volumeUuid = identity?.volumeUuid ?: root.volumeUuid,
                enabled = true,
                removed = false,
                availability = RootAvailability.OK,
            ),
        )
        return true
    }

    override suspend fun deleteSongFile(songId: Long): Boolean {
        val song = songDao.getById(songId) ?: return false
        if (!SongDelete.canDeleteFile(song)) return false
        if (!fileTreeSource.delete(song.docUri)) return false
        purgeSongRows(listOf(songId))
        return true
    }

    private suspend fun purgeSongRows(songIds: List<Long>) {
        if (songIds.isEmpty()) return
        for (id in songIds) {
            variantDao.deleteBySong(id)
            val set = stemSetDao.getBySong(id)
            if (set != null) {
                stemDao.deleteByStemSet(set.id)
                stemSetDao.deleteBySong(id)
            }
            savedMixDao.delete(id)
        }
        songTagValueDao?.deleteForSongs(songIds)
        songDao.deleteByIds(songIds)
        searchIndex?.delete(songIds)
    }

    override suspend fun updateFolder(folder: Folder) {
        folderDao.updateRules(folder)
        writeFolderRule(folder)
    }

    /**
     * §4 folder_rules write-through: the rule is stored by (rootKey, relPath) so it survives
     * folder-row regeneration and root re-add. A rule back at defaults deletes its row.
     */
    private suspend fun writeFolderRule(folder: Folder) {
        val dao = folderRuleDao ?: return
        val rootKey = rootDao.getById(folder.rootId)?.rootKey ?: return
        val rule = FolderRule(
            rootKey = rootKey,
            relPath = folder.relPath,
            flags = folder.flags,
            flagsRecursive = folder.flagsRecursive,
            tagMask = TagMaskJson.encode(folder.disabledTagFields),
            compilationMode = folder.compilationMode.takeIf { it != CompilationMode.AUTO },
        )
        if (rule.isDefault) dao.delete(rootKey, folder.relPath) else dao.upsert(rule)
    }

    /** Stems of a song's set; empty when the set's STEMS root is disabled (§19.1 per-root enable). */
    override suspend fun stemsForSong(songId: Long): List<Stem> {
        val set = stemSetDao.getPlayableBySong(songId) ?: return emptyList()
        return stemDao.getByStemSet(set.id)
    }

    /** Null when no present instrumental exists, or its INSTRUMENTAL root is disabled (§19.1). */
    override suspend fun instrumentalUri(songId: Long): String? =
        MissingVariant.presentInstrumentalUri(variantDao.getPlayableBySong(songId))

    override suspend fun savedMixForSong(songId: Long): SavedMix? = savedMixDao.get(songId)

    override suspend fun setFavorite(songId: Long, favorite: Boolean) =
        songDao.setFavorite(songId, favorite)

    override suspend fun setRating(songId: Long, rating: Int) =
        songDao.setRating(songId, SongRating.clamp(rating), System.currentTimeMillis())

    private suspend fun ensureStemProfiles() {
        if (stemProfileDao.getAll().isEmpty()) {
            DefaultStemProfiles.seed().forEach { stemProfileDao.upsert(it) }
        }
    }
}
