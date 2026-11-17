package dev.trackforge.player.core.data.playback

/**
 * How remote surfaces (media session / notification / lock screen / AVRCP, and the home-screen
 * widgets) show a restored row that is held because its root is unreachable (§5 [R5-05],
 * §9 [R9-12], BN-124 exit, BN-215).
 *
 * Such a row is current but unprepared: the surfaces must not show it as an ordinary paused
 * track. Its second line reads [LABEL] instead of the artist, it has no seekable position, and a
 * Play press runs the normal skip-with-toast path in [PlaybackController.play].
 */
object HeldRowPresentation {
    const val LABEL = "Storage not available"

    /** Media session extras key (Boolean) set on the held row's metadata. */
    const val EXTRA_UNAVAILABLE = "dev.trackforge.player.UNAVAILABLE"

    /** True when [session]'s current row is held as unavailable (and visible on this surface). */
    fun isHeld(session: PlaybackSession): Boolean =
        session.currentEntry != null && session.currentUnavailable != null

    /** The second line (artist line) for the current row on remote surfaces. */
    fun secondLine(session: PlaybackSession, artist: String?): String? =
        if (isHeld(session)) LABEL else artist
}
