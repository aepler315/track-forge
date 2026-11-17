package dev.trackforge.player.core.data.net

import kotlinx.coroutines.delay

/** Time source for [OnlineClient] and [TokenBucket]; tests drive it from the coroutine test scheduler. */
interface OnlineClock {
    /** Monotonic milliseconds, for limiter spacing. */
    fun nowMs(): Long

    /** Wall-clock epoch milliseconds, for HTTP-date `Retry-After` values. */
    fun wallMs(): Long

    suspend fun sleep(ms: Long) {
        if (ms > 0) delay(ms)
    }

    companion object {
        val SYSTEM: OnlineClock = object : OnlineClock {
            override fun nowMs(): Long = System.nanoTime() / 1_000_000
            override fun wallMs(): Long = System.currentTimeMillis()
        }
    }
}

/**
 * Token bucket (§15 [R15-09], §21.3 [R21.3-38]): at most [capacity] requests in a burst, one
 * token back every [refillMs]. MusicBrainz uses capacity 1 and 1000 ms, i.e. ≤1 req/s app-wide.
 *
 * Not thread-safe by itself; [OnlineClient] calls it under the provider's mutex.
 */
class TokenBucket(
    private val capacity: Int,
    private val refillMs: Long,
    private val clock: OnlineClock,
) {
    init {
        require(capacity >= 1 && refillMs > 0)
    }

    private var tokens = capacity.toDouble()
    private var updatedAt = Long.MIN_VALUE

    /** Milliseconds until a token is free (0 = now). */
    fun waitMs(): Long {
        refill()
        if (tokens >= 1.0) return 0
        return kotlin.math.ceil((1.0 - tokens) * refillMs).toLong()
    }

    /** Waits for a token and takes it. */
    suspend fun acquire() {
        while (true) {
            val wait = waitMs()
            if (wait <= 0) {
                tokens -= 1.0
                return
            }
            clock.sleep(wait)
        }
    }

    private fun refill() {
        val now = clock.nowMs()
        if (updatedAt == Long.MIN_VALUE) {
            updatedAt = now
            return
        }
        val elapsed = now - updatedAt
        if (elapsed > 0) {
            tokens = (tokens + elapsed.toDouble() / refillMs).coerceAtMost(capacity.toDouble())
            updatedAt = now
        }
    }
}
