package dev.trackforge.player.core.data.playback

import timber.log.Timber

/**
 * §8.3b [R8.3b-01] consumer side of the engine's event ring (BN-232): drains every available
 * event, oldest first, and hands each to [onEvent] in order, one at a time, never merging or
 * coalescing. Run it from one transport thread only. [drain] fills a buffer of
 * [TransportEvent.FIELDS] longs per event and returns the count (`NativeEngine.drainEvents`);
 * a failing drain (no native library) counts as empty.
 */
class TransportEventPump(
    private val drain: (LongArray) -> Int,
    private val onEvent: suspend (TransportEvent) -> Unit,
) {
    private val buf = LongArray(TransportEvent.FIELDS * BATCH)
    private var failureLogged = false

    /** Drains until the engine has nothing more; returns how many events were delivered. */
    suspend fun pumpOnce(): Int {
        var total = 0
        while (true) {
            val n = try {
                drain(buf).coerceIn(0, BATCH)
            } catch (t: Throwable) {
                // Track ends depend on these events: never fail silently (logged once).
                if (!failureLogged) {
                    failureLogged = true
                    Timber.e(t, "Transport event drain failed; engine events are not delivered")
                }
                0
            }
            for (i in 0 until n) {
                val event = TransportEvent.decode(buf, i) ?: continue
                onEvent(event)
                total += 1
            }
            if (n < BATCH) return total
        }
    }

    companion object {
        const val BATCH = 64
    }
}
