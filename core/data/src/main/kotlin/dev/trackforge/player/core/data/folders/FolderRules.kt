package dev.trackforge.player.core.data.folders

import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.hasFlag
import dev.trackforge.player.core.model.withFlag
import dev.trackforge.player.core.model.withoutFlag

/**
 * Folders-tab tree + Folder Rules sheet (§18.2 / §19.1). Flag inheritance at query time is
 * [dev.trackforge.player.core.data.excludedFolderIds]; this object only shapes the editor.
 */
object FolderRules {

    data class Row(
        val folder: Folder,
        val depth: Int,
        val hasChildren: Boolean,
        val expanded: Boolean,
    ) {
        val displayName: String get() = folderDisplayName(folder)
        val glyphs: List<String> get() = flagGlyphs(folder)
    }

    fun folderDisplayName(folder: Folder): String =
        folder.relPath.substringAfterLast('/').ifBlank { "(root)" }

    fun flagGlyphs(folder: Folder): List<String> = FolderFlag.entries.mapNotNull { flag ->
        if (!folder.flags.hasFlag(flag)) {
            null
        } else if (folder.flagsRecursive.hasFlag(flag)) {
            "${glyph(flag)}↓"
        } else {
            glyph(flag)
        }
    }

    fun glyph(flag: FolderFlag): String = when (flag) {
        FolderFlag.EXCL_SHUFFLE -> "shuffle"
        FolderFlag.EXCL_SEARCH -> "search"
        FolderFlag.EXCL_STATS -> "stats"
        FolderFlag.HIDE_REMOTE -> "remote"
        FolderFlag.PRIVATE -> "private"
    }

    fun flagTitle(flag: FolderFlag): String = when (flag) {
        FolderFlag.EXCL_SHUFFLE -> "Exclude from shuffle"
        FolderFlag.EXCL_SEARCH -> "Exclude from search"
        FolderFlag.EXCL_STATS -> "Exclude from stats"
        FolderFlag.HIDE_REMOTE -> "Hide from Auto / Bluetooth"
        FolderFlag.PRIVATE -> "Private"
    }

    fun tagFieldTitle(field: TagMaskField): String = when (field) {
        TagMaskField.TITLE -> "Title"
        TagMaskField.ARTIST -> "Artist"
        TagMaskField.ALBUM_ARTIST -> "Album artist"
        TagMaskField.ALBUM -> "Album"
        TagMaskField.TRACK -> "Track"
        TagMaskField.DISC -> "Disc"
        TagMaskField.YEAR -> "Year"
        TagMaskField.GENRE -> "Genre"
        TagMaskField.COMPOSER -> "Composer"
        TagMaskField.COMMENT -> "Comment"
    }

    /**
     * Depth-first rows of [folders], children hidden unless the parent id is in [expandedIds].
     * Siblings use numeric-aware natural sort (§18.1 Folders).
     */
    fun visibleRows(folders: List<Folder>, expandedIds: Set<Long>): List<Row> {
        if (folders.isEmpty()) return emptyList()
        val byParent = folders.groupBy { it.parentId }
        val ids = folders.map { it.id }.toSet()
        val roots = folders
            .filter { it.parentId == null || it.parentId !in ids }
            .sortedWith(compareBy(NaturalSort, ::folderDisplayName))
        val out = ArrayList<Row>(folders.size)
        fun walk(folder: Folder, depth: Int) {
            val children = (byParent[folder.id] ?: emptyList())
                .sortedWith(compareBy(NaturalSort, ::folderDisplayName))
            val expanded = folder.id in expandedIds
            out += Row(folder, depth, children.isNotEmpty(), expanded)
            if (expanded) {
                for (child in children) walk(child, depth + 1)
            }
        }
        for (root in roots) walk(root, 0)
        return out
    }

    fun defaultExpandedIds(folders: List<Folder>): Set<Long> {
        val ids = folders.map { it.id }.toSet()
        return folders
            .filter { it.parentId == null || it.parentId !in ids }
            .map { it.id }
            .toSet()
    }

    fun setFlag(folder: Folder, flag: FolderFlag, on: Boolean): Folder {
        val flags = if (on) folder.flags.withFlag(flag) else folder.flags.withoutFlag(flag)
        val recursive = if (on) folder.flagsRecursive else folder.flagsRecursive.withoutFlag(flag)
        return folder.copy(flags = flags, flagsRecursive = recursive)
    }

    fun setRecursive(folder: Folder, flag: FolderFlag, on: Boolean): Folder {
        val recursive = if (on) folder.flagsRecursive.withFlag(flag) else folder.flagsRecursive.withoutFlag(flag)
        val flags = if (on) folder.flags.withFlag(flag) else folder.flags
        return folder.copy(flags = flags, flagsRecursive = recursive)
    }

    fun setTagFieldEnabled(folder: Folder, field: TagMaskField, enabled: Boolean): Folder {
        val next = if (enabled) folder.disabledTagFields - field else folder.disabledTagFields + field
        return folder.copy(disabledTagFields = next)
    }

    object NaturalSort : Comparator<String> {
        override fun compare(a: String, b: String): Int = compareNatural(a, b)
    }

    fun compareNatural(a: String, b: String): Int {
        val left = a.lowercase()
        val right = b.lowercase()
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val leftDigit = left[i].isDigit()
            val rightDigit = right[j].isDigit()
            if (leftDigit && rightDigit) {
                val (leftNum, iNext) = readNumber(left, i)
                val (rightNum, jNext) = readNumber(right, j)
                val cmp = when {
                    leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                    else -> left.substring(i, iNext).compareTo(right.substring(j, jNext))
                }
                if (cmp != 0) return cmp
                i = iNext
                j = jNext
            } else {
                val cmp = left[i].compareTo(right[j])
                if (cmp != 0) return cmp
                i += 1
                j += 1
            }
        }
        return (left.length - i).compareTo(right.length - j)
    }

    private fun readNumber(s: String, start: Int): Pair<Long?, Int> {
        var end = start
        while (end < s.length && s[end].isDigit()) end += 1
        return s.substring(start, end).toLongOrNull() to end
    }
}
