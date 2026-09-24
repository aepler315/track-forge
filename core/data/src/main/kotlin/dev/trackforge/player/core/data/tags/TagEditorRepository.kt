package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.TagBackupDao
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.TagBackup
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
    private val tagBackupDao: TagBackupDao,
    private val settings: SettingsRepository,
    private val lookup: MetadataLookup,
) : TagEditorRepository {

    override suspend fun load(songId: Long): Song? = songDao.getById(songId)

    override suspend fun hasBackup(songId: Long): Boolean = tagBackupDao.get(songId) != null

    override suspend fun save(songId: Long, fields: TagFields) {
        val song = songDao.getById(songId) ?: return
        val backupOn = settings.observeValue(SettingsKeys.BACKUP_TAGS_BEFORE_WRITE).first()
            .ifBlank { "true" }
            .toBooleanStrictOrNull() ?: true
        if (backupOn && tagBackupDao.get(songId) == null) {
            tagBackupDao.insertIfAbsent(
                TagBackup(
                    songId = songId,
                    originalTagBlob = TagEditor.fromSong(song).encode(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
        songDao.upsert(TagEditor.apply(song, fields))
    }

    override suspend fun restore(songId: Long): Boolean {
        val song = songDao.getById(songId) ?: return false
        val backup = tagBackupDao.get(songId) ?: return false
        val fields = runCatching { TagFields.decode(backup.originalTagBlob) }.getOrNull() ?: return false
        songDao.upsert(TagEditor.apply(song, fields))
        return true
    }

    override suspend fun fetch(query: TagFields): List<TagCandidate> = lookup.search(query)
}
