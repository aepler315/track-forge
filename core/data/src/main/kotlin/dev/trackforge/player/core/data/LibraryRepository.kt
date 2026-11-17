package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Read/write surface over the library database for feature modules — no DAOs cross this boundary. */
interface LibraryRepository {
    fun observeRoots(): Flow<List<Root>>

    /**
     * §5 R5-05: enabled roots that cannot be reached right now (Access lost / Unmounted). Their
     * songs stay listed but render greyed and are skipped at prepare with a toast.
     */
    fun observeUnavailableRootIds(): Flow<Set<Long>> =
        observeRoots().map { SongAvailability.unavailableRootIds(it) }.distinctUntilChanged()

    /** §5 R5-05 / R5-21: roots whose songs are skipped at prepare (unreachable or removed). */
    fun observeBlockedRoots(): Flow<BlockedRoots> =
        observeRoots().map { SongAvailability.blockedRoots(it) }.distinctUntilChanged()
    fun observeFoldersInRoot(rootId: Long): Flow<List<Folder>>
    fun observeAllFolders(): Flow<List<Folder>>
    fun observeAllSongs(): Flow<List<Song>>
    fun observeSongsInFolder(folderId: Long): Flow<List<Song>>
    fun observeVariants(songId: Long): Flow<List<Variant>>
    fun observeStemSet(songId: Long): Flow<StemSet?>
    fun observeStems(stemSetId: Long): Flow<List<Stem>>
    fun observeStemRegistry(): Flow<List<StemRegistryEntry>>
    fun observeSavedMix(songId: Long): Flow<SavedMix?>
    fun observeStemProfiles(): Flow<List<StemProfile>>
    suspend fun saveMix(mix: SavedMix)
    suspend fun deleteMix(songId: Long)
    suspend fun upsertStemProfile(profile: StemProfile): Long
    suspend fun deleteStemProfile(id: Long)
    suspend fun addRoot(root: Root): Long
    /**
     * §5 R5-21 / R19.1-02: Remove soft-disables the root — its songs, folders, rules and user
     * data are kept (hidden); re-adding the same tree re-enables them. Only Library Health
     * Purge deletes rows.
     */
    suspend fun removeRoot(rootId: Long)

    /**
     * §5 R5-06 Access lost re-pick: points the existing root row at [treeUri] (a freshly granted
     * tree) and marks it available, so the next scan rebinds every file by relPath and keeps
     * every songId. False when [treeUri] is already another root's tree.
     */
    suspend fun rebindRoot(rootId: Long, treeUri: String): Boolean
    /** §18.3 Delete file: SAF-delete the song's document, then drop the library row. */
    suspend fun deleteSongFile(songId: Long): Boolean
    suspend fun updateFolder(folder: Folder)
    suspend fun stemsForSong(songId: Long): List<Stem>
    suspend fun instrumentalUri(songId: Long): String?
    suspend fun savedMixForSong(songId: Long): SavedMix?
    suspend fun setFavorite(songId: Long, favorite: Boolean)
    suspend fun setRating(songId: Long, rating: Int)
}
