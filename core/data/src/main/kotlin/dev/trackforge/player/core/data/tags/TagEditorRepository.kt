package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.SongTagValueDao
import dev.trackforge.player.core.database.dao.TagBackupDao
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.SongTagValue
import dev.trackforge.player.core.model.TagBackup
import dev.trackforge.player.core.settings.SettingsRepository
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
    private val tagBackupDao: TagBackupDao,
    // No setting gates tag writes any more (R19.10-06); kept so the D1 write path and the
    // existing call sites need no constructor change.
    @Suppress("unused") private val settings: SettingsRepository,
    private val lookup: MetadataLookup,
    /** §4 `song_tag_values` follow every edit of the scalar list columns (§5 [R5-28]; null in tests). */
    private val songTagValueDao: SongTagValueDao? = null,
) : TagEditorRepository {

    override suspend fun load(songId: Long): Song? = songDao.getById(songId)

    override suspend fun hasBackup(songId: Long): Boolean = tagBackupDao.get(songId) != null

    override suspend fun save(songId: Long, fields: TagFields) {
        val song = songDao.getById(songId) ?: return
        // §19.10 [R19.10-06]: the backup before the first write is unconditional; the old toggle
        // (meta.backupTagsBeforeWrite) is a removed key and its stored value is ignored (BN-446).
        if (tagBackupDao.get(songId) == null) {
            tagBackupDao.insertIfAbsent(
                TagBackup(
                    songId = songId,
                    originalTagBlob = TagEditor.fromSong(song).encode(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
        writeSong(TagEditor.apply(song, fields))
    }

    override suspend fun restore(songId: Long): Boolean {
        val song = songDao.getById(songId) ?: return false
        val backup = tagBackupDao.get(songId) ?: return false
        val fields = runCatching { TagFields.decode(backup.originalTagBlob) }.getOrNull() ?: return false
        writeSong(TagEditor.apply(song, fields))
        return true
    }

    /** Keeps `song_tag_values` the list form of the edited artist/albumArtist/genre/composer. */
    private suspend fun writeSong(song: Song) {
        songDao.upsert(song)
        songTagValueDao?.replaceForSong(song.id, SongTagValue.fromScalars(song))
    }

    override suspend fun fetch(query: TagFields): List<TagCandidate> = lookup.search(query)
}
