package dev.trackforge.player.core.model

/** Tag fields a folder's mask can disable (§5/§19.1); disabled fields fall back to filename/folder derivation. */
enum class TagMaskField {
    TITLE,
    ARTIST,
    ALBUM_ARTIST,
    ALBUM,
    TRACK,
    DISC,
    YEAR,
    GENRE,
    COMPOSER,
    COMMENT,
}
