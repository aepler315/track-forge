package dev.trackforge.player.core.model

/**
 * §4 `songs.ratingSource` / §5 [R5-31]: who set the stored rating. Scans change `rating` only
 * while the source is [TAG]; an in-app edit sets [USER] and the scanner then leaves it alone.
 */
enum class RatingSource {
    TAG,
    USER,
}
