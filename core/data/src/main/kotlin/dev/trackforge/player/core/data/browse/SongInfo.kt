package dev.trackforge.player.core.data.browse

import dev.trackforge.player.core.model.Song
import java.util.Locale

/** §18.3 song Info sheet: tech + path rows derived from the [Song] row. */
object SongInfo {

    fun rows(song: Song): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(12)
        fun add(label: String, value: String?) {
            val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            out += label to trimmed
        }
        add("Title", song.title)
        add("Artist", song.artist)
        add("Album artist", song.albumArtist)
        add("Album", song.album)
        add("Duration", formatDuration(song.durationMs))
        add("Format", formatTech(song))
        add("ReplayGain", formatReplayGain(song))
        add("File", song.fileName)
        add("Path", song.docUri)
        add("Size", formatSize(song.fileSize))
        return out
    }

    fun formatDuration(durationMs: Long): String? {
        if (durationMs <= 0L) return null
        val totalSec = durationMs / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatTech(song: Song): String? {
        val codec = song.codec?.trim()?.takeIf { it.isNotEmpty() }
        val rate = song.sampleRate?.takeIf { it > 0 }?.let { "${it / 1000} kHz" }
        val depth = song.bitDepth?.takeIf { it > 0 }?.let { "$it-bit" }
        val parts = listOfNotNull(codec, depth, rate)
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun formatReplayGain(song: Song): String? {
        val track = song.rgTrackGain?.let { String.format(Locale.US, "%+.2f dB", it) } ?: return null
        val album = song.rgAlbumGain?.let { String.format(Locale.US, "album %+.2f dB", it) }
        return if (album != null) "track $track · $album" else "track $track"
    }

    private fun formatSize(bytes: Long): String? {
        if (bytes <= 0L) return null
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }
}
