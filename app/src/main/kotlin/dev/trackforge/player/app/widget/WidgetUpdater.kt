package dev.trackforge.player.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.app.MainActivity
import dev.trackforge.player.app.R
import dev.trackforge.player.core.common.ArtSource
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.HeldRowPresentation
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.data.playback.PlaybackPresentation
import dev.trackforge.player.core.data.playback.PlaybackSession
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.core.settings.WidgetOptions
import dev.trackforge.player.core.settings.WidgetStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Pushes [PlaybackSession] onto every TrackForge home-screen widget (§18.7). */
@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playbackController: PlaybackController,
    private val presentation: PlaybackPresentation,
    private val settings: SettingsRepository,
    private val privacy: PrivacyController,
    private val library: LibraryRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val manager: AppWidgetManager get() = AppWidgetManager.getInstance(context)

    @Volatile private var cachedOptions: Map<String, WidgetStyle> = mapOf(WidgetOptions.DEFAULT_ID to WidgetOptions.DEFAULT)
    @Volatile private var cachedFolders: List<Folder> = emptyList()
    @Volatile private var cachedRevealed: Boolean = false

    init {
        scope.launch {
            combine(
                presentation.phone,
                settings.observeValue(SettingsKeys.WIDGET_OPTIONS),
                privacy.state,
                library.observeAllFolders(),
            ) { session, raw, priv, folders ->
                WidgetPush(session, WidgetOptions.parse(raw), priv.revealed, folders)
            }.collect { push ->
                cachedOptions = push.options
                cachedFolders = push.folders
                cachedRevealed = push.revealed
                pushAll(push.session, push.options, push.folders, push.revealed)
            }
        }
    }

    fun update(kind: WidgetKind, ids: IntArray) {
        if (ids.isEmpty()) return
        push(kind, ids, presentation.phone.value, cachedOptions, cachedFolders, cachedRevealed)
    }

    fun onDeleted(ids: IntArray) {
        scope.launch {
            val live = liveIds() - ids.toSet()
            val next = WidgetOptions.prune(
                WidgetOptions.parse(settings.observeValue(SettingsKeys.WIDGET_OPTIONS).first()),
                live,
            )
            settings.setValue(SettingsKeys.WIDGET_OPTIONS, WidgetOptions.encode(next))
        }
    }

    private fun liveIds(): Set<Int> = WidgetKind.entries.flatMap { kind ->
        manager.getAppWidgetIds(ComponentName(context, kind.providerClass)).asList()
    }.toSet()

    private fun pushAll(
        session: PlaybackSession,
        options: Map<String, WidgetStyle>,
        folders: List<Folder>,
        revealed: Boolean,
    ) {
        for (kind in WidgetKind.entries) {
            val ids = manager.getAppWidgetIds(ComponentName(context, kind.providerClass))
            if (ids.isNotEmpty()) push(kind, ids, session, options, folders, revealed)
        }
    }

    private fun push(
        kind: WidgetKind,
        ids: IntArray,
        session: PlaybackSession,
        options: Map<String, WidgetStyle>,
        folders: List<Folder>,
        revealed: Boolean,
    ) {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        for (id in ids) {
            val views = RemoteViews(context.packageName, kind.layoutRes)
            bind(views, id, session, WidgetOptions.styleFor(options, id), night, kind, folders, revealed)
            manager.updateAppWidget(id, views)
        }
    }

    private fun bind(
        views: RemoteViews,
        widgetId: Int,
        session: PlaybackSession,
        style: WidgetStyle,
        night: Boolean,
        kind: WidgetKind,
        folders: List<Folder>,
        revealed: Boolean,
    ) {
        val dark = WidgetOptions.isDark(style, night)
        views.setInt(R.id.widget_root, "setBackgroundColor", WidgetOptions.backgroundArgb(style, dark))
        val fg = WidgetOptions.foregroundArgb(dark)
        val song = PrivacyFilter.publicSong(session.currentSong, folders, revealed)
        views.setTextViewText(R.id.widget_title, song?.title ?: song?.fileName ?: context.getString(R.string.widget_nothing))
        views.setTextColor(R.id.widget_title, fg)
        // BN-215: a held row on an unreachable root reads "Storage not available", not its artist.
        val secondLine = if (song != null) HeldRowPresentation.secondLine(session, song.artist) else null
        views.setTextViewText(R.id.widget_artist, secondLine.orEmpty())
        views.setTextColor(R.id.widget_artist, fg)
        views.setImageViewResource(
            R.id.widget_play,
            if (session.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
        views.setContentDescription(
            R.id.widget_play,
            context.getString(if (session.isPlaying) R.string.widget_pause else R.string.widget_play),
        )
        val artUri = song?.artSource?.let { ArtSource.coilModel(it) }
        if (kind != WidgetKind.Bar) {
            if (artUri != null) {
                views.setViewVisibility(R.id.widget_art, View.VISIBLE)
                views.setImageViewUri(R.id.widget_art, Uri.parse(artUri))
            } else {
                views.setImageViewResource(R.id.widget_art, android.R.drawable.ic_menu_gallery)
            }
        }
        views.setOnClickPendingIntent(R.id.widget_play, action(WidgetActionReceiver.ACTION_PLAY_PAUSE, widgetId))
        views.setOnClickPendingIntent(R.id.widget_next, action(WidgetActionReceiver.ACTION_NEXT, widgetId))
        views.setOnClickPendingIntent(R.id.widget_prev, action(WidgetActionReceiver.ACTION_PREV, widgetId))
        views.setOnClickPendingIntent(R.id.widget_open, openApp(widgetId))
        if (kind == WidgetKind.Queue) {
            bindQueue(views, widgetId, session, fg, folders, revealed)
        }
    }

    private fun bindQueue(
        views: RemoteViews,
        widgetId: Int,
        session: PlaybackSession,
        fg: Int,
        folders: List<Folder>,
        revealed: Boolean,
    ) {
        val ids = intArrayOf(R.id.widget_q1, R.id.widget_q2, R.id.widget_q3, R.id.widget_q4)
        val hidden = if (revealed) emptySet() else PrivacyFilter.privateFolderIds(folders)
        val upcoming = session.queue
            .dropWhile { it.queueItem.id != session.currentEntry?.queueItem?.id }
            .drop(1)
            .filter { PrivacyFilter.publicSong(it.song, folders, revealed) != null }
            .take(4)
        for (i in ids.indices) {
            val row = upcoming.getOrNull(i)
            if (row == null) {
                views.setViewVisibility(ids[i], View.GONE)
            } else {
                views.setViewVisibility(ids[i], View.VISIBLE)
                val label = row.song.title ?: row.song.fileName
                views.setTextViewText(ids[i], label)
                views.setTextColor(ids[i], fg)
                views.setOnClickPendingIntent(
                    ids[i],
                    action(WidgetActionReceiver.ACTION_PLAY_QUEUE_ITEM, widgetId, row.queueItem.id),
                )
            }
        }
    }

    private fun action(action: String, widgetId: Int, queueItemId: Long = -1L): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).setAction(action)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .putExtra(WidgetActionReceiver.EXTRA_QUEUE_ITEM_ID, queueItemId)
        val request = widgetId * 10 + action.hashCode() and 0x7fffffff
        return PendingIntent.getBroadcast(
            context,
            request,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openApp(widgetId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            widgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

private data class WidgetPush(
    val session: PlaybackSession,
    val options: Map<String, WidgetStyle>,
    val revealed: Boolean,
    val folders: List<Folder>,
)
