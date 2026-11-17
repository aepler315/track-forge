package dev.trackforge.player.core.data.eq

import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §12 [R12-15] host side of the EQ chain crossfade (BN-145 exit (a), BN-165).
 *
 * The engine crossfades the old and new EQ chains over 20 ms when a snapshot's
 * `DspConfig.eqSwapGen` differs from the last one, and ramps coefficients otherwise. This is the
 * one process-wide, monotonic source of that value: every [PlaybackDspBuilder] build reads
 * [current], so an unrelated re-apply (a ReplayGain or limiter change) carries the same value and
 * never fades.
 *
 * Two ways the value moves:
 * - [bump]: a caller announces a swap the settings cannot show by their shape, before writing it:
 *   an A/B toggle in the band editor, loading a library preset or an imported `.wseq` into the
 *   working set, a Revert in the band editor. The write then triggers the debounced re-apply
 *   (`DspSettingsObserver`), which reads the bumped value together with the new bands.
 * - [forStructure]: the builder passes the structural shape of the EQ it is about to play (on/off,
 *   which preset it comes from, band count, band types and enabled flags). A changed shape bumps:
 *   EQ on/off, a profile or route swap to another preset, band add/remove and a band type change.
 *   Drags and numeric edits keep the shape, so they keep ramping.
 *
 * [dev.trackforge.player.core.data.output.PlaybackDspBuilder] is the only caller of
 * [forStructure]. Every build (current song, pre-opened next song, live re-apply) reads the live
 * settings and the active profile, so they all see the same shape and the same generation.
 */
@Singleton
class EqSwapGeneration @Inject constructor() {
    private val gen = AtomicInteger(0)
    private var lastShape: Any? = null

    /** The generation the next built config carries. */
    val current: Int get() = gen.get()

    /** Announces a swap; the next build carries a new generation. Returns it. */
    fun bump(): Int = gen.incrementAndGet()

    /** [current] after bumping when [shape] differs from the last one seen (the first never bumps). */
    @Synchronized
    fun forStructure(shape: Any): Int {
        val previous = lastShape
        lastShape = shape
        return if (previous != null && previous != shape) bump() else current
    }
}
