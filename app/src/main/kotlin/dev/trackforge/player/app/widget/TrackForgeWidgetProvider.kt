package dev.trackforge.player.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import dagger.hilt.android.EntryPointAccessors

abstract class TrackForgeWidgetProvider : AppWidgetProvider() {
    abstract val kind: WidgetKind

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        entry(context).widgetUpdater().update(kind, appWidgetIds)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        entry(context).widgetUpdater().onDeleted(appWidgetIds)
    }

    private fun entry(context: Context): WidgetEntryPoint =
        EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
}

class BarWidgetProvider : TrackForgeWidgetProvider() {
    override val kind: WidgetKind = WidgetKind.Bar
}

class ArtWidgetProvider : TrackForgeWidgetProvider() {
    override val kind: WidgetKind = WidgetKind.Art
}

class QueueWidgetProvider : TrackForgeWidgetProvider() {
    override val kind: WidgetKind = WidgetKind.Queue
}
