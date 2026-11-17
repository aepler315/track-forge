package dev.trackforge.player.core.data.stats

import dev.trackforge.player.core.data.excludedFolderIds
import dev.trackforge.player.core.database.dao.DailyStatsDao
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.PlayEventDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.model.DailyStat
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.PlayEvent
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultStatsRepository @Inject constructor(
    private val playEventDao: PlayEventDao,
    private val dailyStatsDao: DailyStatsDao,
    private val songDao: SongDao,
    private val folderDao: FolderDao,
    private val settingsRepository: SettingsRepository,
) : StatsRepository {

    override suspend fun recordPlayEvent(request: PlayEventRequest) {
        if (request.incognito) return

        val song = songDao.getById(request.songId) ?: return
        val excluded = excludedFolderIds(folderDao.getAll(), FolderFlag.EXCL_STATS)
        if (song.folderId in excluded) return

        val thresholdPercent = settingsRepository.statsCountThresholdPercent.first()
        val thresholdMinutes = settingsRepository.statsCountThresholdMinutes.first()

        // §14: counts at >=percent of the track OR >=N minutes, whichever is satisfied first.
        // Unknown duration (0) leaves only the absolute-minutes rule in play.
        val completed =
            (song.durationMs > 0 && request.msListened * 100 >= song.durationMs * thresholdPercent) ||
                request.msListened >= thresholdMinutes * 60_000L

        playEventDao.insert(
            PlayEvent(
                songId = request.songId,
                startedAt = request.startedAt,
                msListened = request.msListened,
                completed = completed,
                skippedAtMs = request.skippedAtMs,
                variantMode = request.variantMode,
                stemsAltered = request.stemsAltered,
                tempoAtPlay = request.tempoAtPlay,
                pitchAtPlay = request.pitchAtPlay,
                outputDeviceKey = request.outputDeviceKey,
                contextType = request.contextType,
                contextId = request.contextId,
                sessionId = request.sessionId,
                endReason = request.endReason,
                // §14 [R14-11]: the event date is the local date at startedAt under this offset.
                tzOffsetMin = TimeZone.getDefault().getOffset(request.startedAt) / 60_000,
            ),
        )
    }

    override suspend fun rollupDay(date: String, windowStartMs: Long, windowEndMs: Long) {
        val events = playEventDao.getInWindow(windowStartMs, windowEndMs)

        val perSong = events.groupBy { it.songId }.map { (songId, songEvents) ->
            DailyStat(
                date = date,
                songId = songId,
                plays = songEvents.count { it.completed },
                msListened = songEvents.sumOf { it.msListened },
                skips = songEvents.count { it.skippedAtMs != null },
            )
        }
        val global = DailyStat(
            date = date,
            songId = null,
            plays = events.count { it.completed },
            msListened = events.sumOf { it.msListened },
            skips = events.count { it.skippedAtMs != null },
        )

        dailyStatsDao.deleteByDate(date)
        dailyStatsDao.insertAll(perSong + global)
    }

    override fun observeDailyStats(): Flow<List<DailyStat>> = dailyStatsDao.observeAll()

    override fun observePlayCountsBySong(): Flow<Map<Long, Int>> =
        dailyStatsDao.observePlayCountsBySong().map { rows -> rows.associate { it.songId to it.plays } }

    override fun observeEventsForSong(songId: Long): Flow<List<PlayEvent>> = playEventDao.observeBySong(songId)
}
