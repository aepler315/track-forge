package dev.trackforge.player.core.common

/**
 * §4 / §18.4 song rating: 0–10 half-stars, shown as five stars.
 * Tap star N: empty/other → full (2N); full → half (2N-1); half → 0.
 */
object SongRating {
    const val MAX = 10
    const val STARS = 5

    enum class Fill { EMPTY, HALF, FULL }

    fun clamp(rating: Int): Int = rating.coerceIn(0, MAX)

    fun fill(star: Int, rating: Int): Fill {
        val n = star.coerceIn(1, STARS)
        val r = clamp(rating)
        val full = n * 2
        return when {
            r >= full -> Fill.FULL
            r == full - 1 -> Fill.HALF
            else -> Fill.EMPTY
        }
    }

    fun cycle(current: Int, star: Int): Int {
        val n = star.coerceIn(1, STARS)
        val full = n * 2
        val half = full - 1
        val r = clamp(current)
        return when (r) {
            full -> half
            half -> 0
            else -> full
        }
    }
}
