package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class WidgetOptionsTest {

    @Test
    fun `blank or garbage falls back to system default`() {
        assertThat(WidgetOptions.parse("").getValue(WidgetOptions.DEFAULT_ID)).isEqualTo(WidgetOptions.DEFAULT)
        assertThat(WidgetOptions.parse("not-json").getValue(WidgetOptions.DEFAULT_ID).theme)
            .isEqualTo(WidgetOptions.THEME_SYSTEM)
    }

    @Test
    fun `encode then parse round-trips default and per-id styles`() {
        val original = WidgetOptions.set(
            WidgetOptions.set(emptyMap(), WidgetOptions.DEFAULT_ID, WidgetStyle("dark", 20)),
            "12",
            WidgetStyle("light", 40),
        )
        val round = WidgetOptions.parse(WidgetOptions.encode(original))
        assertThat(round[WidgetOptions.DEFAULT_ID]).isEqualTo(WidgetStyle("dark", 20))
        assertThat(round["12"]).isEqualTo(WidgetStyle("light", 40))
        assertThat(WidgetOptions.styleFor(round, 12)).isEqualTo(WidgetStyle("light", 40))
        assertThat(WidgetOptions.styleFor(round, 99)).isEqualTo(WidgetStyle("dark", 20))
    }

    @Test
    fun `prune drops stale ids and keeps default`() {
        val map = mapOf(
            WidgetOptions.DEFAULT_ID to WidgetStyle("system", 0),
            "1" to WidgetStyle("dark", 10),
            "2" to WidgetStyle("light", 0),
        )
        val pruned = WidgetOptions.prune(map, liveIds = setOf(2))
        assertThat(pruned.keys).containsExactly(WidgetOptions.DEFAULT_ID, "2")
    }

    @Test
    fun `theme and transparency are clamped`() {
        val style = WidgetOptions.parse("""{"default":{"theme":"neon","transparency":99}}""")
            .getValue(WidgetOptions.DEFAULT_ID)
        assertThat(style.theme).isEqualTo(WidgetOptions.THEME_SYSTEM)
        assertThat(style.transparency).isEqualTo(80)
        assertThat(WidgetOptions.isDark(WidgetStyle("light", 0), systemNight = true)).isFalse()
        assertThat(WidgetOptions.isDark(WidgetStyle("system", 0), systemNight = true)).isTrue()
    }
}
