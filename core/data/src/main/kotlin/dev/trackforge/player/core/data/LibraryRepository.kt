package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.Variant
import kotlinx.coroutines.flow.Flow

/** Read/write surface over the library database for feature modules — no DAOs cross this boundary. */
interface LibraryRepository {
    fun observeRoots(): Flow<List<Root>>
    fun observeFoldersInRoot(rootId: Long): Flow<List<Folder>>
    fun observeAllSongs(): Flow<List<Song>>
    fun observeSongsInFolder(folderId: Long): Flow<List<Song>>
    fun observeVariants(songId: Long): Flow<List<Variant>>
    fun observeStemSet(songId: Long): Flow<StemSet?>
    fun observeStems(stemSetId: Long): Flow<List<Stem>>
    fun observeStemRegistry(): Flow<List<StemRegistryEntry>>
    fun observeSavedMix(songId: Long): Flow<SavedMix?>
    suspend fun saveMix(mix: SavedMix)
    suspend fun addRoot(root: Root): Long
}
