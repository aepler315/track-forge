package dev.trackforge.player.app.shortcuts

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import timber.log.Timber
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.app.MainActivity
import dev.trackforge.player.app.R
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PlaylistRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** §17 launcher shortcuts: Shuffle All, Resume, Search, last playlist. */
@Singleton
class LauncherShortcuts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playback: PlaybackController,
    private val library: LibraryRepository,
    private val playlists: PlaylistRepository,
    private val privacy: PrivacyController,
) {
    fun publish() {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcuts = listOf(
            shortcut(ID_SHUFFLE, context.getString(R.string.shortcut_shuffle), android.R.drawable.ic_menu_sort_by_size),
            shortcut(ID_RESUME, context.getString(R.string.shortcut_resume), android.R.drawable.ic_media_play),
            shortcut(ID_SEARCH, context.getString(R.string.shortcut_search), android.R.drawable.ic_menu_search),
            shortcut(ID_LAST_PLAYLIST, context.getString(R.string.shortcut_last_playlist), android.R.drawable.ic_menu_agenda),
        )
        try {
            manager.dynamicShortcuts = shortcuts
        } catch (error: RuntimeException) {
            Timber.w(error, "Unable to publish launcher shortcuts")
        }
    }

    fun reportUsed(id: String) {
        if (id !in setOf(ID_SHUFFLE, ID_RESUME, ID_SEARCH, ID_LAST_PLAYLIST)) return
        try {
            context.getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(id)
        } catch (error: RuntimeException) {
            // Launcher bookkeeping must not prevent the requested action from running.
            Timber.w(error, "Unable to report launcher shortcut usage")
        }
    }

    suspend fun handle(id: String) {
        when (id) {
            ID_SHUFFLE -> {
                val songs = library.observeAllSongs().first()
                val folders = library.observeAllFolders().first()
                val visible = PrivacyFilter.visibleSongs(songs, folders, privacy.state.value.revealed)
                playback.playSongIds(
                    visible.map { it.id },
                    shuffle = true,
                    honorShuffleExclusions = true,
                )
            }
            ID_RESUME -> playback.play()
            ID_LAST_PLAYLIST -> {
                val lists = playlists.observePlaylists().first()
                val last = lists.maxByOrNull { it.updatedAt } ?: lists.firstOrNull() ?: return
                val ids = playlists.observeItems(last.id).first().mapNotNull { it.song?.id }
                if (ids.isNotEmpty()) playback.playSongIds(ids)
            }
        }
    }

    private fun shortcut(id: String, label: String, icon: Int): ShortcutInfo {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION)
            .putExtra(EXTRA_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return ShortcutInfo.Builder(context, id)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(Icon.createWithResource(context, icon))
            .setIntent(intent)
            .build()
    }

    companion object {
        const val ACTION = "dev.trackforge.player.SHORTCUT"
        const val EXTRA_ID = "shortcut"
        const val ID_SHUFFLE = "shuffle_all"
        const val ID_RESUME = "resume"
        const val ID_SEARCH = "search"
        const val ID_LAST_PLAYLIST = "last_playlist"
    }
}
