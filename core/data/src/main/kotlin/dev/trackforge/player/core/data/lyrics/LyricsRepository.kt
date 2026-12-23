package dev.trackforge.player.core.data.lyrics

import dev.trackforge.player.core.common.LrcParser
import dev.trackforge.player.core.common.LyricsLine
import dev.trackforge.player.core.common.ParsedLyrics
import dev.trackforge.player.core.database.dao.LyricsDao
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.model.Lyrics
import dev.trackforge.player.core.model.LyricsSource
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class LyricsView(
    val lyrics: Lyrics? = null,
    val parsed: ParsedLyrics = ParsedLyrics(emptyList(), synced = false),
) {
    val lines: List<LyricsLine> get() = parsed.lines
    val synced: Boolean get() = parsed.synced
}

interface LrclibClient {
    suspend fun fetch(artist: String?, title: String?, album: String?): Pair<String, Boolean>?
}

interface LyricsRepository {
    fun observe(songId: Long): Flow<LyricsView>
    suspend fun resolve(song: Song): Lyrics?
    suspend fun fetch(song: Song): Lyrics?
    suspend fun setOffset(songId: Long, offsetMs: Long)
}

@Singleton
class DefaultLyricsRepository @Inject constructor(
    private val lyricsDao: LyricsDao,
    private val fileTree: FileTreeSource,
    private val tagExtractor: TagExtractor,
    private val settings: SettingsRepository,
    private val lrclib: LrclibClient,
) : LyricsRepository {

    override fun observe(songId: Long): Flow<LyricsView> =
        lyricsDao.observe(songId).map { row ->
            LyricsView(lyrics = row, parsed = row?.body?.let { LrcParser.parse(it) } ?: ParsedLyrics(emptyList(), false))
        }

    /**
     * Tag parsing and SAF sibling reads are disk I/O. Callers include Now Playing's
     * viewModelScope (main), so the work hops here (§21.1 [R21.1-10]; StrictMode caught it on
     * the D1 emulator run, BN-106). Tests swap it.
     */
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    override suspend fun resolve(song: Song): Lyrics? = withContext(ioDispatcher) { resolveOnIo(song) }

    private suspend fun resolveOnIo(song: Song): Lyrics? {
        lyricsDao.get(song.id)?.let { return it }
        val embedded = tagExtractor.extract(song.docUri)?.lyrics?.trim().orEmpty()
        if (embedded.isNotEmpty()) {
            val parsed = LrcParser.parse(embedded)
            val row = Lyrics(song.id, LyricsSource.EMBEDDED, parsed.synced, embedded)
            lyricsDao.upsert(row)
            return row
        }
        val sidecar = fileTree.readSibling(song.docUri, lrcName(song.fileName))
            ?.toString(Charsets.UTF_8)
        if (!sidecar.isNullOrBlank()) {
            val parsed = LrcParser.parse(sidecar)
            val row = Lyrics(song.id, LyricsSource.LRC, parsed.synced, sidecar)
            lyricsDao.upsert(row)
            return row
        }
        val auto = settings.observeValue(SettingsKeys.AUTO_FETCH_LYRICS).first()
            .ifBlank { "false" }.toBooleanStrictOrNull() ?: false
        return if (auto) fetchOnIo(song) else null
    }

    override suspend fun fetch(song: Song): Lyrics? = withContext(ioDispatcher) { fetchOnIo(song) }

    private suspend fun fetchOnIo(song: Song): Lyrics? {
        val enabled = settings.observeValue(SettingsKeys.LRCLIB_ENABLED).first()
            .ifBlank { "true" }.toBooleanStrictOrNull() ?: true
        if (!enabled) return null
        val got = lrclib.fetch(song.artist, song.title ?: song.fileName.substringBeforeLast('.'), song.album)
            ?: return null
        val (body, synced) = got
        val row = lyricsDao.upsertShown(Lyrics(song.id, LyricsSource.ONLINE, synced, body))
        val saveSidecar = settings.observeValue(SettingsKeys.SAVE_LRC_SIDECAR).first()
            .ifBlank { "true" }.toBooleanStrictOrNull() ?: true
        if (saveSidecar) {
            // Read-only storage / createDocument failure: DB row is the fallback (§19.10).
            fileTree.writeSibling(song.docUri, lrcName(song.fileName), body.toByteArray(Charsets.UTF_8))
        }
        return row
    }

    override suspend fun setOffset(songId: Long, offsetMs: Long) {
        val shown = lyricsDao.get(songId) ?: return
        lyricsDao.setOffset(songId, shown.source, offsetMs)
    }

    private fun lrcName(fileName: String): String = fileName.substringBeforeLast('.') + ".lrc"
}
