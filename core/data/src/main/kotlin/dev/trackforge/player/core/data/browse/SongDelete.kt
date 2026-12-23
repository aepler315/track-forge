package dev.trackforge.player.core.data.browse

import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.Song

/** §18.3 Delete file (SAF confirm). Cue children share the source file and are not deleted this way. */
object SongDelete {

    /** Files on a Plex server are read-only (BN-460). */
    fun canDeleteFile(song: Song): Boolean =
        !song.isCueChild && song.docUri.isNotBlank() && !PlexUris.isPlex(song.docUri)

    fun confirmMessage(song: Song): String {
        val name = song.fileName.trim().ifBlank { song.title?.trim().orEmpty() }.ifBlank { "this file" }
        return "Delete $name from storage? This cannot be undone."
    }
}
