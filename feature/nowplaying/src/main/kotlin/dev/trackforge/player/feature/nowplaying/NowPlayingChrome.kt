package dev.trackforge.player.feature.nowplaying

import kotlin.math.abs

/** Rows shown by the R18.4-10 queue peek. */
internal const val UP_NEXT_PEEK = 5

/** §19.8 "Gesture: double-tap art" (R18.4-02): Favorite (default) · Play/pause · None. */
enum class DoubleTapAction {
    FAVORITE, PLAY_PAUSE, NONE;

    companion object {
        fun parse(raw: String): DoubleTapAction = when (raw) {
            "play_pause" -> PLAY_PAUSE
            "none" -> NONE
            else -> FAVORITE
        }
    }
}

/** What an art-zone drag means (R18.4-02 horizontal swipe = prev/next, R18.4-10 swipe-up = queue peek). */
enum class ArtDrag { PREVIOUS, NEXT, QUEUE_PEEK, NONE }

/** The art-zone gestures that are live right now. */
data class ArtGestures(
    val swipe: Boolean,
    val doubleTap: DoubleTapAction,
    val longPressMenu: Boolean,
    val queuePeek: Boolean,
)

/**
 * §19.8 Now Playing visibility and gesture rows, §18.9 haptics (BN-265): `ui.npRating`,
 * `ui.npFavorite`, `ui.npSecondaryRow`, `ui.npQueuePeek`, `ui.gestureArtSwipe`,
 * `ui.gestureDoubleTap`, `ui.gestureLongPressMenu`, `ui.haptics`. Defaults are the registry's.
 */
data class NowPlayingChrome(
    val showRating: Boolean = true,
    val showFavorite: Boolean = true,
    /** R18.4-07 jump-back · practice · sleep timer · EQ · queue. */
    val secondaryRow: Boolean = true,
    /** R18.4-10 swipe-up queue peek. */
    val queuePeek: Boolean = true,
    val artSwipe: Boolean = true,
    val doubleTap: DoubleTapAction = DoubleTapAction.FAVORITE,
    val longPressMenu: Boolean = true,
    /** R18.9-08: when off, no haptics fire. */
    val haptics: Boolean = true,
) {
    /** R18.4-02: while the lyrics overlay is shown, art swipe, double-tap and long-press are suspended. */
    fun artGestures(lyricsShown: Boolean): ArtGestures = ArtGestures(
        swipe = artSwipe && !lyricsShown,
        doubleTap = if (lyricsShown) DoubleTapAction.NONE else doubleTap,
        longPressMenu = longPressMenu && !lyricsShown,
        queuePeek = queuePeek && !lyricsShown,
    )

    companion object {
        /** Values in [KEYS] order, as the settings store returns them. */
        fun parse(values: List<String>): NowPlayingChrome {
            require(values.size == KEYS.size)
            fun on(i: Int) = values[i] != "false"
            return NowPlayingChrome(
                showRating = on(0),
                showFavorite = on(1),
                secondaryRow = on(2),
                queuePeek = on(3),
                artSwipe = on(4),
                doubleTap = DoubleTapAction.parse(values[5]),
                longPressMenu = on(6),
                haptics = on(7),
            )
        }

        val KEYS: List<String> = listOf(
            "ui.npRating",
            "ui.npFavorite",
            "ui.npSecondaryRow",
            "ui.npQueuePeek",
            "ui.gestureArtSwipe",
            "ui.gestureDoubleTap",
            "ui.gestureLongPressMenu",
            "ui.haptics",
        )

        /**
         * Classifies a finished art-zone drag by its total offset (pixels; y grows downwards). The
         * dominant axis wins; a drag shorter than [thresholdPx] on that axis is no gesture.
         */
        fun classifyDrag(dx: Float, dy: Float, thresholdPx: Float, gestures: ArtGestures): ArtDrag = when {
            abs(dx) >= abs(dy) && abs(dx) >= thresholdPx && gestures.swipe ->
                if (dx < 0) ArtDrag.NEXT else ArtDrag.PREVIOUS
            abs(dy) > abs(dx) && dy <= -thresholdPx && gestures.queuePeek -> ArtDrag.QUEUE_PEEK
            else -> ArtDrag.NONE
        }
    }
}
