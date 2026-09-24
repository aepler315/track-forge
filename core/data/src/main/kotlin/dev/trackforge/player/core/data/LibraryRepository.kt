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

/** Read/write surface over the library database for feature modules — no DAOs cross this boundary. */
interface LibraryRepository {
    fun observeRoots(): Flow<List<Root>>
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
    /** Drops the root and its folders/songs/variants/stems; reindexes remaining sortOrder. */
    suspend fun deleteRoot(rootId: Long)
    /** §18.3 Delete file: SAF-delete the song's document, then drop the library row. */
    suspend fun deleteSongFile(songId: Long): Boolean
    suspend fun updateFolder(folder: Folder)
    suspend fun stemsForSong(songId: Long): List<Stem>
    suspend fun instrumentalUri(songId: Long): String?
    suspend fun savedMixForSong(songId: Long): SavedMix?
    suspend fun setFavorite(songId: Long, favorite: Boolean)
    suspend fun setRating(songId: Long, rating: Int)
}
