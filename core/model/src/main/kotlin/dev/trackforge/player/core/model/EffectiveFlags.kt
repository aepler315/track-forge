package dev.trackforge.player.core.model

/**
 * §4 [R4-03] folder flag resolution: a flag is in effect on a folder when the folder carries it,
 * or when any ancestor carries it with the matching recursive bit. A descendant cannot clear an
 * inherited flag. Used by the v13 migration, the DAO refresh and the scanner, so the materialised
 * `folders.effectiveFlags` has one definition.
 */
object EffectiveFlags {

    /** The columns the resolution needs, so the migration can use it without an entity. */
    data class Node(val id: Long, val parentId: Long?, val flags: Int, val flagsRecursive: Int)

    fun Folder.toFlagNode(): Node = Node(id, parentId, flags, flagsRecursive)

    /** Effective flags of [node]; [parentOf] looks an ancestor up by id. A parent cycle ends the walk. */
    fun resolve(node: Node, parentOf: (Long) -> Node?): Int {
        var result = node.flags
        val visited = hashSetOf(node.id)
        var parent = node.parentId?.let(parentOf)
        while (parent != null && visited.add(parent.id)) {
            result = result or (parent.flags and parent.flagsRecursive)
            parent = parent.parentId?.let(parentOf)
        }
        return result
    }

    fun resolveAll(nodes: Collection<Node>): Map<Long, Int> {
        val byId = nodes.associateBy { it.id }
        return nodes.associate { it.id to resolve(it, byId::get) }
    }
}
