package dev.trackforge.player.core.data

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.hasFlag

/**
 * §16 private-folder visibility. Phone surfaces honor [revealed]; Android Auto / Bluetooth browse
 * always hide PRIVATE even while the phone session is revealed.
 */
object PrivacyFilter {

    fun privateFolderIds(folders: List<Folder>): Set<Long> =
        excludedFolderIds(folders, FolderFlag.PRIVATE)

    fun visibleSongs(songs: List<Song>, folders: List<Folder>, revealed: Boolean): List<Song> {
        if (revealed) return songs
        val hidden = privateFolderIds(folders)
        return songs.filter { it.folderId !in hidden }
    }

    fun visibleFolders(folders: List<Folder>, revealed: Boolean): List<Folder> {
        if (revealed) return folders
        val hidden = privateFolderIds(folders)
        return folders.filter { it.id !in hidden }
    }

    fun isPrivateSong(song: Song?, folders: List<Folder>): Boolean {
        if (song == null) return false
        return song.folderId in privateFolderIds(folders)
    }

    /** Now-playing / widget / BT metadata: hide the title until the session is revealed. */
    fun publicSong(song: Song?, folders: List<Folder>, revealed: Boolean): Song? {
        if (song == null) return null
        val byId = folders.associateBy { it.id }
        var folderId: Long? = song.folderId
        val visited = mutableSetOf<Long>()
        while (folderId != null) {
            if (!visited.add(folderId)) return null
            val folder = byId[folderId] ?: return null
            folderId = folder.parentId
        }
        if (!revealed && isPrivateSong(song, folders)) return null
        return song
    }

    /**
     * Remote surfaces (Auto, Bluetooth browse) never list PRIVATE, regardless of reveal.
     * Same id set AutoBrowse already unions with HIDE_REMOTE.
     */
    fun remoteHiddenFolderIds(folders: List<Folder>): Set<Long> = privateFolderIds(folders)

    fun effectiveIncognito(
        manualIncognito: Boolean,
        revealed: Boolean,
        autoIncognitoWhenRevealed: Boolean,
    ): Boolean = manualIncognito || (revealed && autoIncognitoWhenRevealed)

    /** Play events write nothing while incognito, or for unrevealed private songs. */
    fun suppressStats(
        incognito: Boolean,
        revealed: Boolean,
        songIsPrivate: Boolean,
    ): Boolean = incognito || (songIsPrivate && !revealed)

    fun requiresBiometric(revealMethod: String): Boolean = revealMethod == BIOMETRIC

    fun markedPrivate(folders: List<Folder>): List<Folder> =
        folders.filter { it.flags.hasFlag(FolderFlag.PRIVATE) }

    const val SESSION = "session"
    const val BIOMETRIC = "biometric"
}
