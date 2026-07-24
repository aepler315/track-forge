package dev.trackforge.player.core.data

import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SavedMixDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import kotlinx.coroutines.flow.Flow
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
) : LibraryRepository {
    override fun observeRoots(): Flow<List<Root>> = rootDao.observeAll()
    override fun observeFoldersInRoot(rootId: Long): Flow<List<Folder>> = folderDao.observeByRoot(rootId)
    override fun observeAllSongs(): Flow<List<Song>> = songDao.observeAll()
    override fun observeSongsInFolder(folderId: Long): Flow<List<Song>> = songDao.observeByFolder(folderId)
    override fun observeVariants(songId: Long): Flow<List<Variant>> = variantDao.observeBySong(songId)
    override fun observeStemSet(songId: Long): Flow<StemSet?> = stemSetDao.observeBySong(songId)
    override fun observeStems(stemSetId: Long): Flow<List<Stem>> = stemDao.observeByStemSet(stemSetId)
    override fun observeStemRegistry(): Flow<List<StemRegistryEntry>> = stemRegistryDao.observeAll()

    override fun observeSavedMix(songId: Long): Flow<SavedMix?> = savedMixDao.observe(songId)

    override suspend fun saveMix(mix: SavedMix) = savedMixDao.upsert(mix)

    override suspend fun addRoot(root: Root): Long = rootDao.upsert(root)
}
