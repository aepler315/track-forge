package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.SongTagValueDao
import dev.trackforge.player.core.data.search.SearchIndexMaintainer
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.SongTagValue
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

interface MetadataLookup {
    suspend fun search(query: TagFields): List<TagCandidate>
}

interface TagEditorRepository {
    suspend fun load(songId: Long): Song?
    suspend fun hasBackup(songId: Long): Boolean
    suspend fun save(songId: Long, fields: TagFields)
    suspend fun restore(songId: Long): Boolean
    suspend fun fetch(query: TagFields): List<TagCandidate>
}

@Singleton
class DefaultTagEditorRepository @Inject constructor(
    private val songDao: SongDao,
    private val backups: TagBackupStore,
    private val settings: SettingsRepository,
    private val lookup: MetadataLookup,
    /** §4 `song_tag_values` follow every edit of the scalar list columns (§5 [R5-28]; null in tests). */
    private val songTagValueDao: SongTagValueDao? = null,
    private val searchIndex: SearchIndexMaintainer? = null,
) : TagEditorRepository {

    override suspend fun load(songId: Long): Song? = songDao.getById(songId)

    override suspend fun hasBackup(songId: Long): Boolean = backups.has(songId)

    override suspend fun save(songId: Long, fields: TagFields) {
        val song = songDao.getById(songId) ?: return
        val backupOn = settings.observeValue(SettingsKeys.BACKUP_TAGS_BEFORE_WRITE).first()
            .ifBlank { "true" }
            .toBooleanStrictOrNull() ?: true
        if (backupOn) backups.backUpOnce(song, TagEditor.fromSong(song).encode())
        writeSong(TagEditor.apply(song, fields))
    }

    override suspend fun restore(songId: Long): Boolean {
        val song = songDao.getById(songId) ?: return false
        val backup = backups.read(songId) ?: return false
        val fields = runCatching { TagFields.decode(backup) }.getOrNull() ?: return false
        writeSong(TagEditor.apply(song, fields))
        return true
    }

    /** Keeps `song_tag_values` the list form of the edited artist/albumArtist/genre/composer. */
    private suspend fun writeSong(song: Song) {
        songDao.upsert(song)
        songTagValueDao?.replaceForSong(song.id, SongTagValue.fromScalars(song))
        searchIndex?.upsert(listOf(song.id))
    }

    override suspend fun fetch(query: TagFields): List<TagCandidate> = lookup.search(query)
}
