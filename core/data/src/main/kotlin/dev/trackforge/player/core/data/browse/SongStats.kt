package dev.trackforge.player.core.data.browse

import dev.trackforge.player.core.model.PlayEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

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

    fun rows(
        summary: Summary,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(5)
        out += "Plays" to summary.plays.toString()
        out += "Listens" to summary.listens.toString()
        out += "Skips" to summary.skips.toString()
        out += "Time listened" to formatListened(summary.msListened)
        summary.lastStartedAt?.let { out += "Last played" to formatTimestamp(it, zone, locale) }
        return out
    }

    fun formatListened(ms: Long): String {
        if (ms <= 0L) return "0:00"
        return SongInfo.formatDuration(ms) ?: "0:00"
    }

    /** §18.3 "Last played": the device's zone and locale (not UTC), localized medium date + short time. */
    fun formatTimestamp(
        epochMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
        .withZone(zone)
        .format(Instant.ofEpochMilli(epochMs))

    fun canGoToAlbum(album: String?): Boolean = !album.isNullOrBlank()
}
