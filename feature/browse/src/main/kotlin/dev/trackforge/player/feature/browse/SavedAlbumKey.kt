package dev.trackforge.player.feature.browse

import dev.trackforge.player.core.data.browse.AlbumKey

/**
 * Encodes an [AlbumKey] as one SavedStateHandle string (`folderId` NUL `title`), so a list-detail
 * selection survives recreation and process death (§18.0a [R18.0a-04]). NUL cannot occur in a
 * folder id and is the separator the album list keys already use.
 */
internal object SavedAlbumKey {
    private const val SEPARATOR = '\u0000'

    fun encode(key: AlbumKey): String = "${key.folderId}$SEPARATOR${key.title}"

    fun decode(value: String?): AlbumKey? {
        if (value == null) return null
        val at = value.indexOf(SEPARATOR)
        if (at <= 0) return null
        val folderId = value.substring(0, at).toLongOrNull() ?: return null
        return AlbumKey(folderId, value.substring(at + 1))
    }
}
