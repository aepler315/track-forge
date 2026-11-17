package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.CueSheet
import dev.trackforge.player.core.common.CueSheetParser
import dev.trackforge.player.core.common.CueTrack
import timber.log.Timber

/**
 * §5 R5-34 embedded cue → the same [CueSheet] the sidecar path feeds into child generation.
 *
 * - FLAC CUESHEET block first: its sample-exact starts define the children. The block carries
 *   no titles, so a CUESHEET tag in the same file (when present) contributes TITLE/PERFORMER
 *   per matching TRACK number and the sheet-level TITLE/PERFORMER.
 * - Otherwise the CUESHEET tag text is parsed like a sidecar. FILE lines are ignored — the
 *   source is the containing file — except that a multi-FILE sheet is unsupported (R5-38) and
 *   yields null.
 */
object EmbeddedCueSheets {

    fun toCueSheet(cue: EmbeddedCue?): CueSheet? {
        if (cue == null || cue.isEmpty) return null
        val textSheet = cue.text?.takeIf { it.isNotBlank() }?.let { text ->
            try {
                CueSheetParser.parse(text)
            } catch (e: RuntimeException) {
                Timber.w(e, "Unparseable embedded CUESHEET tag")
                null
            }
        }?.takeIf { it.tracks.isNotEmpty() }

        if (cue.blockTracks.isNotEmpty()) {
            val starts = cue.blockTracks.sortedBy { it.second }
            val textByNumber = textSheet?.tracks?.associateBy { it.number }.orEmpty()
            val tracks = starts.mapIndexed { index, (number, startMs) ->
                val text = textByNumber[number]
                CueTrack(
                    number = number,
                    title = text?.title,
                    performer = text?.performer ?: textSheet?.performer,
                    startMs = startMs,
                    endMs = starts.getOrNull(index + 1)?.second,
                )
            }
            return CueSheet(
                fileName = null,
                performer = textSheet?.performer,
                title = textSheet?.title,
                tracks = tracks,
                fileNames = emptyList(),
            )
        }

        val sheet = textSheet ?: return null
        if (sheet.fileNames.size > 1) {
            Timber.w("Embedded multi-FILE CUESHEET is not supported (R5-38); ignored")
            return null
        }
        return sheet.copy(
            fileName = null,
            fileNames = emptyList(),
            tracks = sheet.tracks.map { it.copy(fileName = null) },
        )
    }
}
