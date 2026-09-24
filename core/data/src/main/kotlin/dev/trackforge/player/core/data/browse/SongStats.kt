package dev.trackforge.player.core.data.browse

import dev.trackforge.player.core.model.PlayEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** §18.3 per-song Stats page: roll up [PlayEvent] rows (dashboards themselves are M4). */
object SongStats {

    data class Summary(
        val listens: Int = 0,
        val plays: Int = 0,
        val skips: Int = 0,
        val msListened: Long = 0L,
        val lastStartedAt: Long? = null,
    )

    fun summarize(events: List<PlayEvent>): Summary = Summary(
        listens = events.size,
        plays = events.count { it.completed },
        skips = events.count { it.skippedAtMs != null },
        msListened = events.sumOf { it.msListened.coerceAtLeast(0L) },
        lastStartedAt = events.maxOfOrNull { it.startedAt },
    )

    fun rows(summary: Summary): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(5)
        out += "Plays" to summary.plays.toString()
        out += "Listens" to summary.listens.toString()
        out += "Skips" to summary.skips.toString()
        out += "Time listened" to formatListened(summary.msListened)
        summary.lastStartedAt?.let { out += "Last played" to formatTimestamp(it) }
        return out
    }

    fun formatListened(ms: Long): String {
        if (ms <= 0L) return "0:00"
        return SongInfo.formatDuration(ms) ?: "0:00"
    }

    fun formatTimestamp(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMs))
    }

    fun canGoToAlbum(album: String?): Boolean = !album.isNullOrBlank()
}
