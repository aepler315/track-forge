package dev.trackforge.player.app.shortcuts

import android.content.Context
import android.content.pm.ShortcutManager
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test

class LauncherShortcutsTest {
    private val manager = mockk<ShortcutManager>(relaxed = true)
    private val context = mockk<Context> {
        every { getSystemService(ShortcutManager::class.java) } returns manager
    }
    private val shortcuts = LauncherShortcuts(
        context,
        mockk<PlaybackController>(),
        mockk<LibraryRepository>(),
        mockk<PlaylistRepository>(),
        mockk<PrivacyController>(),
    )

    @Test
    fun reportsEveryPublishedShortcutIncludingSearch() {
        listOf(
            LauncherShortcuts.ID_SHUFFLE,
            LauncherShortcuts.ID_RESUME,
            LauncherShortcuts.ID_SEARCH,
            LauncherShortcuts.ID_LAST_PLAYLIST,
        ).forEach { id ->
            shortcuts.reportUsed(id)
            verify(exactly = 1) { manager.reportShortcutUsed(id) }
        }
    }

    @Test
    fun ignoresUnknownShortcutIds() {
        shortcuts.reportUsed("unknown")
        shortcuts.reportUsed("")
        verify(exactly = 0) { manager.reportShortcutUsed(any()) }
    }

    @Test
    fun launcherFailureDoesNotInterruptTheShortcut() {
        every { manager.reportShortcutUsed(any()) } throws IllegalStateException("Launcher unavailable")
        shortcuts.reportUsed(LauncherShortcuts.ID_SEARCH)
        verify(exactly = 1) { manager.reportShortcutUsed(LauncherShortcuts.ID_SEARCH) }
    }
}