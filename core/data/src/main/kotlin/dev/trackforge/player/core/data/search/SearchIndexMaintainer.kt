package dev.trackforge.player.core.data.search

import androidx.room.withTransaction
import dev.trackforge.player.core.common.SearchText
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.database.SearchIndexRow
import dev.trackforge.player.core.database.SongResolved
import dev.trackforge.player.core.model.SettingEntry
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Writes `search_index` (§7 [R7-01], [R7-02]): one row per song holding `SearchText.fold` of its
 * mask-resolved tags (`songs_resolved`, §5 [R5-43]), file name and path.
 *
 * Nothing else keeps the index in step. Every write that changes a song's tags, file name or path
 * must call [upsert], and every song deletion [delete], in the same transaction where there is
 * one. Flags such as `missing` are not indexed; queries join `songs` for them.
 */
@Singleton
class SearchIndexMaintainer @Inject constructor(
    private val db: AppDatabase,
) {
    private val dao = db.searchIndexDao()
    private val rebuildLock = Mutex()

    @Volatile
    private var verified = false

    /**
     * Rebuilds the index unless one of the current [INDEX_VERSION] was completed before: after
     * the v13 migration, after a change to what is indexed, or when a rebuild was interrupted.
     * Cheap once it has succeeded in this process.
     */
    suspend fun ensureBuilt() {
        if (verified) return
        rebuildLock.withLock {
            if (verified) return
            if (db.settingsDao().getValue(VERSION_KEY) != INDEX_VERSION) rebuildLocked()
            verified = true
        }
    }

    /** Rebuilds every row. Safe while songs are being written: each page is read and stored in one transaction. */
    suspend fun rebuildAll() = rebuildLock.withLock { rebuildLocked() }

    private suspend fun rebuildLocked() = withContext(Dispatchers.IO) {
        var after = Long.MIN_VALUE
        var total = 0
        db.withTransaction {
            db.settingsDao().upsert(SettingEntry(VERSION_KEY, "")) // interrupted = not built
            dao.clear()
        }
        while (true) {
            val count = db.withTransaction {
                val page = dao.resolvedPage(after, PAGE)
                if (page.isNotEmpty()) {
                    dao.replace(page.map { it.songId }, page.map { it.toRow() })
                    after = page.last().songId
                }
                page.size
            }
            total += count
            if (count < PAGE) break
        }
        db.settingsDao().upsert(SettingEntry(VERSION_KEY, INDEX_VERSION))
        Timber.i("Search index rebuilt: %d songs", total)
    }

    /** Re-reads [songIds] and replaces their rows; an id with no song loses its row. */
    suspend fun upsert(songIds: Collection<Long>) {
        for (chunk in songIds.distinct().chunked(PAGE)) {
            db.withTransaction { dao.replace(chunk, dao.resolved(chunk).map { it.toRow() }) }
        }
    }

    suspend fun delete(songIds: Collection<Long>) {
        for (chunk in songIds.distinct().chunked(PAGE)) dao.delete(chunk)
    }

    private fun SongResolved.toRow() = SearchIndexRow(
        songId = songId,
        title = fold(title),
        artist = fold(artist),
        albumArtist = fold(albumArtist),
        album = fold(album),
        genre = fold(genre),
        composer = fold(composer),
        comment = fold(comment),
        fileName = fold(fileName),
        relPath = fold(relPath),
    )

    private fun fold(text: String?): String = SearchText.fold(text.orEmpty())

    internal companion object {
        /** Internal watermark in the settings table; not a user setting. */
        const val VERSION_KEY = "search.indexVersion"

        /** Bump when [toRow] or `SearchText.fold` changes what is stored. */
        const val INDEX_VERSION = "1"

        /** Under SQLite's 999 bind limit (API 26). */
        const val PAGE = 500
    }
}
