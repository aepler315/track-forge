package dev.trackforge.player.core.data

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import org.junit.jupiter.api.Test

class PrivacyFilterTest {

    @Test
    fun `unrevealed PRIVATE folder songs are hidden`() {
        val folders = listOf(
            Folder(id = 1, rootId = 1, relPath = "Open"),
            Folder(id = 2, rootId = 1, relPath = "Secret", flags = FolderFlag.PRIVATE.bit),
        )
        val songs = listOf(song(1, 1, "Public"), song(2, 2, "Hidden"))
        assertThat(PrivacyFilter.visibleSongs(songs, folders, revealed = false).map { it.id })
            .containsExactly(1L)
        assertThat(PrivacyFilter.visibleSongs(songs, folders, revealed = true).map { it.id })
            .containsExactly(1L, 2L)
    }

    @Test
    fun `recursive PRIVATE on a parent hides descendants until revealed`() {
        val folders = listOf(
            Folder(
                id = 1,
                rootId = 1,
                relPath = "Vault",
                flags = FolderFlag.PRIVATE.bit,
                flagsRecursive = FolderFlag.PRIVATE.bit,
            ),
            Folder(id = 2, rootId = 1, relPath = "Vault/Inner", parentId = 1),
        )
        val songs = listOf(song(10, 2, "Buried"))
        assertThat(PrivacyFilter.visibleSongs(songs, folders, revealed = false)).isEmpty()
        assertThat(PrivacyFilter.visibleSongs(songs, folders, revealed = true)).hasSize(1)
        assertThat(PrivacyFilter.visibleFolders(folders, revealed = false)).isEmpty()
    }

    @Test
    fun `publicSong blanks now-playing metadata until revealed`() {
        val folders = listOf(Folder(id = 1, rootId = 1, relPath = "Secret", flags = FolderFlag.PRIVATE.bit))
        val song = song(1, 1, "Secret Track")
        assertThat(PrivacyFilter.publicSong(song, folders, revealed = false)).isNull()
        assertThat(PrivacyFilter.publicSong(song, folders, revealed = true)?.title).isEqualTo("Secret Track")
        assertThat(PrivacyFilter.publicSong(null, folders, revealed = false)).isNull()
    }

    @Test
    fun `remote surfaces always hide PRIVATE even while revealed`() {
        val folders = listOf(Folder(id = 1, rootId = 1, relPath = "Secret", flags = FolderFlag.PRIVATE.bit))
        assertThat(PrivacyFilter.remoteHiddenFolderIds(folders)).containsExactly(1L)
        assertThat(PrivacyFilter.isPrivateSong(song(1, 1, "X"), folders)).isTrue()
    }

    @Test
    fun `auto-incognito is effective only while revealed`() {
        assertThat(PrivacyFilter.effectiveIncognito(false, revealed = true, autoIncognitoWhenRevealed = true)).isTrue()
        assertThat(PrivacyFilter.effectiveIncognito(false, revealed = true, autoIncognitoWhenRevealed = false)).isFalse()
        assertThat(PrivacyFilter.effectiveIncognito(false, revealed = false, autoIncognitoWhenRevealed = true)).isFalse()
        assertThat(PrivacyFilter.effectiveIncognito(true, revealed = false, autoIncognitoWhenRevealed = false)).isTrue()
    }

    @Test
    fun `stats are suppressed for incognito and unrevealed private`() {
        assertThat(PrivacyFilter.suppressStats(incognito = true, revealed = false, songIsPrivate = false)).isTrue()
        assertThat(PrivacyFilter.suppressStats(incognito = false, revealed = false, songIsPrivate = true)).isTrue()
        assertThat(PrivacyFilter.suppressStats(incognito = false, revealed = true, songIsPrivate = true)).isFalse()
        assertThat(PrivacyFilter.suppressStats(incognito = false, revealed = false, songIsPrivate = false)).isFalse()
    }

    @Test
    fun `biometric reveal method is the only gated option`() {
        assertThat(PrivacyFilter.requiresBiometric("session")).isFalse()
        assertThat(PrivacyFilter.requiresBiometric("")).isFalse()
        assertThat(PrivacyFilter.requiresBiometric("biometric")).isTrue()
    }

    private fun song(id: Long, folderId: Long, title: String) = Song(
        id = id,
        folderId = folderId,
        normKey = title.lowercase(),
        fileName = "$title.flac",
        docUri = "doc://$title",
        title = title,
        artist = null,
        albumArtist = null,
        album = null,
    )
}
