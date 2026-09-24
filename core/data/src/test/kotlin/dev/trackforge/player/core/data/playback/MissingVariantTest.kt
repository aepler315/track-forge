package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import org.junit.jupiter.api.Test

class MissingVariantTest {

    @Test
    fun `only skip option auto-skips`() {
        assertThat(MissingVariant.isSkip("")).isFalse()
        assertThat(MissingVariant.isSkip(MissingVariant.FALLBACK_MAIN)).isFalse()
        assertThat(MissingVariant.isSkip(MissingVariant.SKIP)).isTrue()
    }

    @Test
    fun `main always has the requested variant`() {
        assertThat(
            MissingVariant.hasRequestedVariant(VariantMode.MAIN, hasInstrumental = false, hasStems = false),
        ).isTrue()
        assertThat(
            MissingVariant.hasRequestedVariant(VariantMode.INST, hasInstrumental = false, hasStems = true),
        ).isFalse()
        assertThat(
            MissingVariant.hasRequestedVariant(VariantMode.STEMS, hasInstrumental = true, hasStems = false),
        ).isFalse()
        assertThat(
            MissingVariant.hasRequestedVariant(VariantMode.INST, hasInstrumental = true, hasStems = false),
        ).isTrue()
    }

    @Test
    fun `presentInstrumentalUri ignores MISSING rows`() {
        val missing = Variant(
            songId = 1,
            type = VariantType.INSTRUMENTAL,
            docUri = "gone",
            status = VariantStatus.MISSING,
        )
        val ok = missing.copy(docUri = "ok", status = VariantStatus.OK)
        assertThat(MissingVariant.presentInstrumentalUri(listOf(missing))).isNull()
        assertThat(MissingVariant.presentInstrumentalUri(listOf(ok))).isEqualTo("ok")
    }

    @Test
    fun `playableIndex returns from when skip is off or the song has the variant`() {
        val has = { i: Int -> i == 0 }
        assertThat(
            MissingVariant.playableIndex(size = 3, from = 1, skip = false, hasVariantAt = has, repeatQueue = false),
        ).isEqualTo(1)
        assertThat(
            MissingVariant.playableIndex(size = 3, from = 0, skip = true, hasVariantAt = has, repeatQueue = false),
        ).isEqualTo(0)
    }

    @Test
    fun `playableIndex walks forward and wraps when repeat queue`() {
        val has = { i: Int -> i == 2 }
        assertThat(
            MissingVariant.playableIndex(size = 3, from = 0, skip = true, hasVariantAt = has, repeatQueue = false),
        ).isEqualTo(2)
        val onlyFirst = { i: Int -> i == 0 }
        assertThat(
            MissingVariant.playableIndex(
                size = 3,
                from = 2,
                skip = true,
                hasVariantAt = onlyFirst,
                repeatQueue = true,
            ),
        ).isEqualTo(0)
        assertThat(
            MissingVariant.playableIndex(
                size = 3,
                from = 2,
                skip = true,
                hasVariantAt = onlyFirst,
                repeatQueue = false,
            ),
        ).isNull()
    }

    @Test
    fun `playableIndex is null when nothing in the queue has the variant`() {
        assertThat(
            MissingVariant.playableIndex(
                size = 2,
                from = 0,
                skip = true,
                hasVariantAt = { false },
                repeatQueue = true,
            ),
        ).isNull()
    }
}
