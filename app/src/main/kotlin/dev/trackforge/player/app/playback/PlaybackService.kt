package dev.trackforge.player.app.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.app.MainActivity
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.PlaybackController
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

/**
 * Media3 session host (§2 M1): notification, lock screen, and headset/AVRCP transport.
 * Does not decode audio — [TrackForgePlayer] forwards to [PlaybackController].
 *
 * Android Auto browse tree is M2 ([MediaLibraryService]); this slice uses [MediaSessionService]
 * only so transport surfaces work without a library browser.
 */
@AndroidEntryPoint
@UnstableApi
class PlaybackService : MediaSessionService() {

    @Inject lateinit var playbackController: PlaybackController

    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = TrackForgePlayer(playbackController, applicationScope)
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
