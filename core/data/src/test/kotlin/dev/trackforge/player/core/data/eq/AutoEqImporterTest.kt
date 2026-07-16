package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class AutoEqImporterTest {

    @Test
    fun `parses preamp and peak filters`() {
        val text = """
            Preamp: -6.4 dB
            Filter 1: ON PK Fc 105 Hz Gain -3.3 dB Q 0.70
            Filter 2: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70
            Filter 3: OFF HS Fc 10000 Hz Gain -2.0 dB Q 0.70
        """.trimIndent()

        val result = AutoEqImporter.parse(text, name = "HD 600")
        assertThat(result.preset.name).isEqualTo("HD 600")
        assertThat(result.preset.preampDb).isWithin(0.01f).of(-6.4f)
        assertThat(result.parsedFilters).isEqualTo(3)
        assertThat(result.preset.bands[0].type).isEqualTo("Peak")
        assertThat(result.preset.bands[0].freqHz).isWithin(0.1f).of(105f)
        assertThat(result.preset.bands[0].gainDb).isWithin(0.01f).of(-3.3f)
        assertThat(result.preset.bands[1].type).isEqualTo("LowShelf")
        assertThat(result.preset.bands[2].enabled).isFalse()
        assertThat(result.preset.bands[2].type).isEqualTo("HighShelf")
    }

    @Test
    fun `empty text yields warning`() {
        val result = AutoEqImporter.parse("hello world")
        assertThat(result.parsedFilters).isEqualTo(0)
        assertThat(result.warnings).isNotEmpty()
    }
}
