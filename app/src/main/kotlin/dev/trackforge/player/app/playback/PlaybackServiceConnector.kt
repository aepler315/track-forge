package dev.trackforge.player.app.playback

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ensures [PlaybackService] is running whenever transport is active so Media3 can publish
 * the notification / lock-screen session. Safe to call repeatedly (startForegroundService
 * coalesces).
 */
@Singleton
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackServiceConnector @Inject constructor(
    @ApplicationContext private val context: Context,
    playbackController: PlaybackController,
    @ApplicationScope scope: CoroutineScope,
) {
    init {
        scope.launch {
            playbackController.session
                // Only while transport is armed — starting a foreground MediaSessionService
                // with no active playback can trip Android's FGS timeout.
                .map { it.isPlaying || it.playWhenReady }
                .distinctUntilChanged()
                .collect { shouldRun ->
                    if (shouldRun) {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, PlaybackService::class.java),
                        )
                    }
                }
        }
    }
}
