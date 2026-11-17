package dev.trackforge.player.core.data.scan

/**
 * §5 [R5-26] / §19.1 scanner rules shared by MAIN, INSTRUMENTAL and STEMS root scans.
 *
 * - Dot-directories (`.trackforge/`, `.git/`, …) are always skipped.
 * - With [respectNoMedia], a directory holding a `.nomedia` file is excluded with everything
 *   below it — the root itself included (a root-level `.nomedia` excludes the whole tree).
 * - [ignorePatterns] are globs matched against the root-relative path: `*` (any run within one
 *   segment), `?` (one character), `**` (any run of segments, `/` included). A pattern without
 *   `/` matches the last segment at any depth (gitignore-style); a trailing `/` matches only
 *   directories. A matching directory excludes everything below it. Case-insensitive.
 * - The minimum-duration filter ([passesMinimumDuration]) applies to MAIN and INSTRUMENTAL
 *   files, never to stems (a short stem is still part of its set).
 */
class ScanFilter(
    val respectNoMedia: Boolean,
    ignorePatterns: List<String>,
    private val minimumDurationMs: Long?,
) {
    private val globs: List<Glob> = ignorePatterns.mapNotNull { Glob.parse(it) }

    fun isDotDirectory(name: String): Boolean = name.startsWith(".")

    /** True when [relPath] (root-relative, `/`-separated) is excluded by an ignore pattern. */
    fun isIgnored(relPath: String, isDirectory: Boolean): Boolean =
        globs.any { it.matches(relPath, isDirectory) }

    fun passesMinimumDuration(durationMs: Long): Boolean =
        minimumDurationMs == null || durationMs >= minimumDurationMs

    private class Glob(private val regex: Regex, private val directoryOnly: Boolean, private val anchored: Boolean) {
        fun matches(relPath: String, isDirectory: Boolean): Boolean {
            if (directoryOnly && !isDirectory) return false
            val target = if (anchored) relPath else relPath.substringAfterLast('/')
            return regex.matches(target)
        }

        companion object {
            fun parse(raw: String): Glob? {
                var pattern = raw.trim()
                if (pattern.isEmpty()) return null
                val directoryOnly = pattern.endsWith("/")
                pattern = pattern.trimEnd('/').trimStart('/')
                if (pattern.isEmpty()) return null
                val anchored = pattern.contains('/')
                return Glob(Regex(toRegex(pattern), RegexOption.IGNORE_CASE), directoryOnly, anchored)
            }

            private fun toRegex(glob: String): String = buildString {
                append('^')
                var i = 0
                while (i < glob.length) {
                    val c = glob[i]
                    when {
                        c == '*' && glob.getOrNull(i + 1) == '*' -> {
                            // "**/" matches zero or more whole segments; a bare "**" any run.
                            if (glob.getOrNull(i + 2) == '/') {
                                append("(?:.*/)?")
                                i += 3
                                continue
                            }
                            append(".*")
                            i += 2
                            continue
                        }
                        c == '*' -> append("[^/]*")
                        c == '?' -> append("[^/]")
                        else -> append(Regex.escape(c.toString()))
                    }
                    i++
                }
                append('$')
            }
        }
    }
}

/** One enumerated, rule-filtered tree entry; [relPath] is root-relative, `/`-separated. */
internal data class TreeNode(
    val relPath: String,
    val docUri: String,
    val isDirectory: Boolean,
    val size: Long,
    val mtime: Long,
)

/**
 * Result of one successful enumeration of a root. [nodes] holds only entries that survive the
 * [ScanFilter] directory/path rules; [rootChildCount] is the raw child count of the tree itself
 * (§5 R5-17: zero children for a root that previously had content aborts reconciliation).
 */
internal data class TreeWalk(
    val nodes: List<TreeNode>,
    val rootChildCount: Int,
    val rootExcluded: Boolean,
) {
    val files: List<TreeNode> get() = nodes.filter { !it.isDirectory }
    val directories: List<TreeNode> get() = nodes.filter { it.isDirectory }
}

/**
 * Walks [treeUri] with one batch child query per directory (§5 R5-01), pruning excluded
 * subtrees as it goes so they cost no further IPC. Propagates [TreeQueryException]: a failed
 * query anywhere in the tree fails the whole walk (the root is then skipped, never reconciled).
 */
internal suspend fun FileTreeSource.walkFiltered(treeUri: String, filter: ScanFilter): TreeWalk {
    val result = mutableListOf<TreeNode>()
    var rootChildCount = 0
    var rootExcluded = false

    suspend fun visit(uri: String, relPath: String, self: TreeNode?) {
        val children = listChildren(uri)
        if (self == null) rootChildCount = children.size
        if (filter.respectNoMedia && children.any { !it.isDirectory && it.name.equals(".nomedia", ignoreCase = true) }) {
            if (self == null) rootExcluded = true
            return
        }
        // A directory is recorded only once it is known not to be excluded by its own .nomedia.
        if (self != null) result += self
        for (child in children) {
            val childRelPath = if (relPath.isEmpty()) child.name else "$relPath/${child.name}"
            if (child.isDirectory) {
                if (filter.isDotDirectory(child.name)) continue
                if (filter.isIgnored(childRelPath, isDirectory = true)) continue
                visit(child.docUri, childRelPath, TreeNode(childRelPath, child.docUri, true, child.size, child.mtime))
            } else {
                if (filter.isIgnored(childRelPath, isDirectory = false)) continue
                result += TreeNode(childRelPath, child.docUri, false, child.size, child.mtime)
            }
        }
    }

    visit(treeUri, "", self = null)
    return TreeWalk(result, rootChildCount, rootExcluded)
}
