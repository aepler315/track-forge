package dev.trackforge.player.core.model

/** Tag fields a folder's mask can disable (§5/§19.1); disabled fields fall back to filename/folder derivation. */
enum class TagMaskField(
    /** Bit in `songs.tagMaskEffective` (set = disabled). Stored and used in view SQL: never renumber. */
    val bit: Int,
) {
    TITLE(1 shl 0),
    ARTIST(1 shl 1),
    ALBUM_ARTIST(1 shl 2),
    ALBUM(1 shl 3),
    TRACK(1 shl 4),
    DISC(1 shl 5),
    YEAR(1 shl 6),
    GENRE(1 shl 7),
    COMPOSER(1 shl 8),
    COMMENT(1 shl 9),
}
