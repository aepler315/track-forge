package dev.trackforge.player.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.app.nav.TrackForgeNavHost
import dev.trackforge.player.app.shortcuts.LauncherShortcuts
import dev.trackforge.player.app.ui.TrackForgeTheme
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

/**
 * The single activity (§18.1 [R18.1-01]). The adaptive navigation shell lives in `app/nav`
 * (§18.0a). Back goes through OnBackPressedDispatcher only, with predictive back enabled in the
 * manifest; this class overrides no back method (§18.0b [R18.0b-04]).
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository

    @Inject lateinit var privacyController: PrivacyController

    @Inject lateinit var launcherShortcuts: LauncherShortcuts

    @Inject lateinit var playbackController: PlaybackController

    @Inject lateinit var libraryRepository: LibraryRepository

    private val incomingShortcut = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingShortcut.value = intent.shortcutId()
        setContent {
            val privacy by privacyController.state.collectAsState()
            val shortcutId by incomingShortcut.collectAsState()
            SideEffect {
                if (privacy.hideInRecents) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            // §5 R5-05 / R5-20: songs skipped at prepare (missing file, unavailable storage).
            LaunchedEffect(Unit) {
                playbackController.notices.collect { message ->
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                }
            }
            LaunchedEffect(shortcutId) {
                val id = shortcutId ?: return@LaunchedEffect
                launcherShortcuts.reportUsed(id)
                if (id != LauncherShortcuts.ID_SEARCH) {
                    launcherShortcuts.handle(id)
                    incomingShortcut.value = null
                }
            }
            TrackForgeTheme(settingsRepository) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TrackForgeNavHost(
                        settings = settingsRepository,
                        library = libraryRepository,
                        launchedFromShortcut = remember { shortcutId != null },
                        openSearch = shortcutId == LauncherShortcuts.ID_SEARCH,
                        onSearchOpened = { incomingShortcut.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingShortcut.value = intent.shortcutId()
    }
}

private fun Intent.shortcutId(): String? =
    getStringExtra(LauncherShortcuts.EXTRA_ID)?.takeIf { it.isNotBlank() }
