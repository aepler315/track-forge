package dev.trackforge.player.app.widget

import dev.trackforge.player.app.R

enum class WidgetKind(
    val layoutRes: Int,
    val label: String,
    val providerClass: String,
) {
    Bar(R.layout.widget_bar, "4×1 bar", "dev.trackforge.player.app.widget.BarWidgetProvider"),
    Art(R.layout.widget_art, "4×2 art", "dev.trackforge.player.app.widget.ArtWidgetProvider"),
    Queue(R.layout.widget_queue, "4×4 queue", "dev.trackforge.player.app.widget.QueueWidgetProvider"),
}
