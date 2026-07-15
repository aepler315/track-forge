package dev.trackforge.player.core.common

/**
 * Gapless / crossfade decision rules (§9).
 *
 * Three independent crossfade durations (manual / shuffle / natural); 0 = off.
 * When [skipCrossfadeOnGaplessAlbums] is on, album continuations and cue children
 * force a hard gapless cut (0 ms) even if a crossfade duration is set.
 */
object TransitionPolicy {

    enum class Kind {
        /** User skipToNext / skipToPrevious / playQueueItem. */
        Manual,
        /** Auto-advance under shuffle (reserved; same as natural until shuffle pools land). */
        ShuffleAdvance,
        /** Track reached natural end. */
        NaturalEnd,
    }

    data class Settings(
        val gapless: Boolean = true,
        val crossfadeManualSec: Int = 0,
        val crossfadeShuffleSec: Int = 0,
        val crossfadeNaturalSec: Int = 0,
        val skipCrossfadeOnGaplessAlbums: Boolean = true,
    )

    /**
     * Crossfade duration in milliseconds for this transition. 0 means gapless cut
     * (if [Settings.gapless]) or a hard stop/reload (if gapless off — host still uses 0
     * and falls back to full re-prepare when next was not pre-opened).
     */
    fun crossfadeMs(
        kind: Kind,
        settings: Settings,
        currentIsCueChild: Boolean,
        nextIsCueChild: Boolean,
        sameAlbumContinuation: Boolean,
    ): Long {
        val configuredSec = when (kind) {
            Kind.Manual -> settings.crossfadeManualSec
            Kind.ShuffleAdvance -> settings.crossfadeShuffleSec
            Kind.NaturalEnd -> settings.crossfadeNaturalSec
        }.coerceIn(0, 10)

        val suppressCrossfade = settings.skipCrossfadeOnGaplessAlbums && (
            currentIsCueChild || nextIsCueChild || sameAlbumContinuation
            )

        return when {
            suppressCrossfade -> 0L
            configuredSec <= 0 -> 0L
            else -> configuredSec * 1000L
        }
    }

    /** How far before the end to pre-open the next track (§8.3 ≈ 10 s). */
    fun prepareLeadMs(crossfadeMs: Long): Long =
        maxOf(10_000L, crossfadeMs + 2_000L)

    fun sameAlbumContinuation(currentAlbum: String?, nextAlbum: String?): Boolean {
        if (currentAlbum.isNullOrBlank() || nextAlbum.isNullOrBlank()) return false
        return currentAlbum.equals(nextAlbum, ignoreCase = true)
    }
}
