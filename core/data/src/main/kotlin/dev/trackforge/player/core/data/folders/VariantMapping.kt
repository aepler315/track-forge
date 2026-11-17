package dev.trackforge.player.core.data.folders

import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType

/**
 * §6 / §19.1 Variant mapping: global pair (every INST/STEMS root matches every MAIN) or a
 * per-main-root table stored as [Root.mappedMainRootId] on INSTRUMENTAL/STEMS rows.
 */
object VariantMapping {

    const val GLOBAL = "global"
    const val PER_ROOT = "per_root"

    data class Row(
        val main: Root,
        val instrumentalRootId: Long?,
        val stemsRootId: Long?,
    )

    fun isPerRoot(raw: String): Boolean = raw == PER_ROOT

    /** Removed roots (§5 R5-21, grant released) are neither rows nor choices. */
    fun rows(roots: List<Root>): List<Row> {
        val mains = roots.filter { it.type == RootType.MAIN && !it.removed }.sortedBy { it.sortOrder }
        val instByMain = firstMappedByMain(roots, RootType.INSTRUMENTAL)
        val stemsByMain = firstMappedByMain(roots, RootType.STEMS)
        return mains.map { main ->
            Row(
                main = main,
                instrumentalRootId = instByMain[main.id],
                stemsRootId = stemsByMain[main.id],
            )
        }
    }

    fun choices(roots: List<Root>, type: RootType): List<Root> =
        roots.filter { it.type == type && !it.removed }.sortedBy { it.sortOrder }

    /**
     * Pins [variantId] (an INSTRUMENTAL or STEMS root) to [mainId]. Null clears the slot.
     * Each variant root maps to at most one main; each main keeps at most one root per type.
     */
    fun mapVariant(
        roots: List<Root>,
        mainId: Long,
        type: RootType,
        variantId: Long?,
    ): List<Root> {
        if (type != RootType.INSTRUMENTAL && type != RootType.STEMS) return roots
        if (roots.none { it.id == mainId && it.type == RootType.MAIN }) return roots
        if (variantId != null && roots.none { it.id == variantId && it.type == type }) return roots
        return roots.map { root ->
            if (root.type != type) return@map root
            when {
                variantId != null && root.id == variantId -> root.copy(mappedMainRootId = mainId)
                root.mappedMainRootId == mainId -> root.copy(mappedMainRootId = null)
                else -> root
            }
        }
    }

    /** In per-root mode an unmapped variant root matches nothing; global ignores [Root.mappedMainRootId]. */
    fun matchesMain(perRoot: Boolean, variantRoot: Root, mainRootId: Long): Boolean {
        if (!perRoot) return true
        return variantRoot.mappedMainRootId == mainRootId
    }

    private fun firstMappedByMain(roots: List<Root>, type: RootType): Map<Long, Long> =
        roots.filter { it.type == type && !it.removed && it.mappedMainRootId != null }
            .sortedBy { it.sortOrder }
            .groupBy { it.mappedMainRootId!! }
            .mapValues { (_, group) -> group.first().id }
}
