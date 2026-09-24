package dev.trackforge.player.core.data.playback

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.VariantMode
import org.junit.jupiter.api.Test

class VariantCycleTest {

    @Test
    fun `main to inst to stems to main when all exist`() {
        assertThat(VariantCycle.next(VariantMode.MAIN, hasInstrumental = true, hasStems = true))
            .isEqualTo(VariantMode.INST)
        assertThat(VariantCycle.next(VariantMode.INST, hasInstrumental = true, hasStems = true))
            .isEqualTo(VariantMode.STEMS)
        assertThat(VariantCycle.next(VariantMode.STEMS, hasInstrumental = true, hasStems = true))
            .isEqualTo(VariantMode.MAIN)
    }

    @Test
    fun `missing modes are skipped`() {
        assertThat(VariantCycle.next(VariantMode.MAIN, hasInstrumental = false, hasStems = true))
            .isEqualTo(VariantMode.STEMS)
        assertThat(VariantCycle.next(VariantMode.MAIN, hasInstrumental = true, hasStems = false))
            .isEqualTo(VariantMode.INST)
        assertThat(VariantCycle.next(VariantMode.MAIN, hasInstrumental = false, hasStems = false))
            .isEqualTo(VariantMode.MAIN)
    }

    @Test
    fun `current mode that disappeared wraps to main`() {
        assertThat(VariantCycle.next(VariantMode.INST, hasInstrumental = false, hasStems = false))
            .isEqualTo(VariantMode.MAIN)
    }
}
