package dev.trackforge.player.core.model

/**
 * Per-folder flag matrix (§4/§19.1). Stored as an [Int] bitmask on [Folder]
 * (`flags` / `flagsRecursive`) rather than a Room-converted collection, since
 * bitwise checks at query/scan time are hot-path and the set is fixed-size.
 */
enum class FolderFlag(val bit: Int) {
    EXCL_SHUFFLE(1 shl 0),
    EXCL_SEARCH(1 shl 1),
    EXCL_STATS(1 shl 2),
    HIDE_REMOTE(1 shl 3),
    PRIVATE(1 shl 4),
}

fun Int.hasFlag(flag: FolderFlag): Boolean = (this and flag.bit) != 0

fun Int.withFlag(flag: FolderFlag): Int = this or flag.bit

fun Int.withoutFlag(flag: FolderFlag): Int = this and flag.bit.inv()

fun folderFlagsOf(vararg flags: FolderFlag): Int = flags.fold(0) { acc, flag -> acc or flag.bit }
