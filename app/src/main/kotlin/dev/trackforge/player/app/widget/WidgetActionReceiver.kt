package dev.trackforge.player.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.core.data.playback.PlaybackController
import javax.inject.Inject

/** Home-screen widget clicks (§18.7). */
@AndroidEntryPoint
class WidgetActionReceiver : BroadcastReceiver() {

    @Inject lateinit var playbackController: PlaybackController

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PLAY_PAUSE -> playbackController.togglePlayPause()
            ACTION_NEXT -> playbackController.skipToNext()
            ACTION_PREV -> playbackController.skipToPrevious()
            ACTION_PLAY_QUEUE_ITEM -> {
                val id = intent.getLongExtra(EXTRA_QUEUE_ITEM_ID, -1L)
                if (id > 0L) playbackController.playQueueItem(id)
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "dev.trackforge.player.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "dev.trackforge.player.widget.NEXT"
        const val ACTION_PREV = "dev.trackforge.player.widget.PREV"
        const val ACTION_PLAY_QUEUE_ITEM = "dev.trackforge.player.widget.PLAY_QUEUE_ITEM"
        const val EXTRA_QUEUE_ITEM_ID = "queue_item_id"
    }
}
