package dev.trackforge.player.core.data.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import org.junit.jupiter.api.Test

class VariantMappingTest {

    @Test
    fun `blank and global are not per-root`() {
        assertThat(VariantMapping.isPerRoot("")).isFalse()
        assertThat(VariantMapping.isPerRoot(VariantMapping.GLOBAL)).isFalse()
        assertThat(VariantMapping.isPerRoot(VariantMapping.PER_ROOT)).isTrue()
    }

    @Test
    fun `rows list each main with its mapped inst and stems`() {
        val roots = listOf(
            root(1, RootType.MAIN, 0),
            root(2, RootType.MAIN, 1),
            root(10, RootType.INSTRUMENTAL, 2, mappedMainRootId = 1),
            root(11, RootType.STEMS, 3, mappedMainRootId = 1),
            root(12, RootType.INSTRUMENTAL, 4, mappedMainRootId = 2),
        )
        val rows = VariantMapping.rows(roots)
        assertThat(rows.map { it.main.id }).containsExactly(1L, 2L).inOrder()
        assertThat(rows[0].instrumentalRootId).isEqualTo(10L)
        assertThat(rows[0].stemsRootId).isEqualTo(11L)
        assertThat(rows[1].instrumentalRootId).isEqualTo(12L)
        assertThat(rows[1].stemsRootId).isNull()
    }

    @Test
    fun `removed roots are neither rows nor choices nor current mappings`() {
        val roots = listOf(
            root(1, RootType.MAIN, 0),
            root(2, RootType.MAIN, 1).copy(removed = true, enabled = false),
            root(10, RootType.INSTRUMENTAL, 2, mappedMainRootId = 1).copy(removed = true, enabled = false),
            root(11, RootType.INSTRUMENTAL, 3),
        )
        val rows = VariantMapping.rows(roots)
        assertThat(rows.map { it.main.id }).containsExactly(1L)
        assertThat(rows.single().instrumentalRootId).isNull()
        assertThat(VariantMapping.choices(roots, RootType.INSTRUMENTAL).map { it.id }).containsExactly(11L)
    }

    @Test
    fun `duplicate mappings for one main keep the first by sortOrder`() {
        val roots = listOf(
            root(1, RootType.MAIN, 0),
            root(10, RootType.INSTRUMENTAL, 1, mappedMainRootId = 1),
            root(11, RootType.INSTRUMENTAL, 2, mappedMainRootId = 1),
        )
        assertThat(VariantMapping.rows(roots).single().instrumentalRootId).isEqualTo(10L)
    }

    @Test
    fun `mapVariant pins one inst per main and moves it off a previous main`() {
        val roots = listOf(
            root(1, RootType.MAIN, 0),
            root(2, RootType.MAIN, 1),
            root(10, RootType.INSTRUMENTAL, 2, mappedMainRootId = 1),
            root(11, RootType.INSTRUMENTAL, 3),
        )
        val moved = VariantMapping.mapVariant(roots, mainId = 2, type = RootType.INSTRUMENTAL, variantId = 10)
        assertThat(moved.single { it.id == 10L }.mappedMainRootId).isEqualTo(2L)
        assertThat(VariantMapping.rows(moved)[0].instrumentalRootId).isNull()
        assertThat(VariantMapping.rows(moved)[1].instrumentalRootId).isEqualTo(10L)

        val swapped = VariantMapping.mapVariant(roots, mainId = 1, type = RootType.INSTRUMENTAL, variantId = 11)
        assertThat(swapped.single { it.id == 10L }.mappedMainRootId).isNull()
        assertThat(swapped.single { it.id == 11L }.mappedMainRootId).isEqualTo(1L)
    }

    @Test
    fun `mapVariant null clears the slot`() {
        val roots = listOf(
            root(1, RootType.MAIN, 0),
            root(10, RootType.INSTRUMENTAL, 1, mappedMainRootId = 1),
        )
        val next = VariantMapping.mapVariant(roots, mainId = 1, type = RootType.INSTRUMENTAL, variantId = null)
        assertThat(next.single { it.id == 10L }.mappedMainRootId).isNull()
    }

    @Test
    fun `mapVariant no-ops on unknown ids or MAIN type`() {
        val roots = listOf(root(1, RootType.MAIN, 0), root(10, RootType.INSTRUMENTAL, 1))
        assertThat(VariantMapping.mapVariant(roots, mainId = 99, type = RootType.INSTRUMENTAL, variantId = 10))
            .isEqualTo(roots)
        assertThat(VariantMapping.mapVariant(roots, mainId = 1, type = RootType.INSTRUMENTAL, variantId = 1))
            .isEqualTo(roots)
        assertThat(VariantMapping.mapVariant(roots, mainId = 1, type = RootType.MAIN, variantId = 10))
            .isEqualTo(roots)
    }

    @Test
    fun `matchesMain is always true globally and requires mappedMainRootId when per-root`() {
        val inst = root(10, RootType.INSTRUMENTAL, 0, mappedMainRootId = 1)
        val unmapped = root(11, RootType.INSTRUMENTAL, 1)
        assertThat(VariantMapping.matchesMain(perRoot = false, inst, mainRootId = 2)).isTrue()
        assertThat(VariantMapping.matchesMain(perRoot = true, inst, mainRootId = 1)).isTrue()
        assertThat(VariantMapping.matchesMain(perRoot = true, inst, mainRootId = 2)).isFalse()
        assertThat(VariantMapping.matchesMain(perRoot = true, unmapped, mainRootId = 1)).isFalse()
    }

    private fun root(
        id: Long,
        type: RootType,
        sortOrder: Int,
        mappedMainRootId: Long? = null,
    ) = Root(
        id = id,
        type = type,
        treeUri = "tree://$id",
        sortOrder = sortOrder,
        mappedMainRootId = mappedMainRootId,
    )
}
