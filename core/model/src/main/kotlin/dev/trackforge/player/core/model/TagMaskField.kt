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
    ;

    /**
     * §5 [R5-43] bit of this field in `songs.tagMaskEffective` (v13). Declaration order is the
     * storage contract: append new fields at the end, never reorder.
     */
    val bit: Int get() = 1 shl ordinal

    companion object {
        fun maskOf(fields: Collection<TagMaskField>): Int = fields.fold(0) { acc, f -> acc or f.bit }
    }
}
