package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SettingsSanitizerTest {

    private fun sanitize(key: String, value: String) =
        SettingsSanitizer.sanitize(SettingsRegistry.require(key), value)

    @Test
    fun `multi-select keeps only known options as a JSON array`() {
        assertThat(sanitize("devices.androidAutoTabs", """["songs","bogus","albums","songs"]"""))
            .isEqualTo("""["songs","albums"]""")
        assertThat(sanitize("devices.androidAutoTabs", "songs, playlists"))
            .isEqualTo("""["songs","playlists"]""")
        // §19.12 offers no Folders tab any more (BN-445).
        assertThat(sanitize("devices.androidAutoTabs", "songs, folders"))
            .isEqualTo("""["songs"]""")
        assertThat(sanitize("devices.androidAutoTabs", """{"x":1}"""))
            .isEqualTo(SettingsRegistry.require("devices.androidAutoTabs").defaultValue)
    }

    @Test
    fun `list editor must be a JSON string array`() {
        assertThat(sanitize(SettingsKeys.IGNORE_PATTERNS, """["*.tmp"," "]""")).isEqualTo("""["*.tmp"]""")
        assertThat(sanitize(SettingsKeys.IGNORE_PATTERNS, "*.tmp, Thumbs.db")).isEqualTo("""["*.tmp","Thumbs.db"]""")
        assertThat(sanitize(SettingsKeys.IGNORE_PATTERNS, "[1,2")).isEqualTo("[]")
        // Leading spaces in JSON values are significant for suffixes.
        assertThat(sanitize(SettingsKeys.INSTRUMENTAL_SUFFIXES, """[" (Inst)"]""")).isEqualTo("""[" (Inst)"]""")
    }

    @Test
    fun `int sliders clamp and snap to their step`() {
        assertThat(sanitize(SettingsKeys.LYRICS_FONT_SIZE, "17")).isEqualTo("18")
        assertThat(sanitize(SettingsKeys.LYRICS_FONT_SIZE, "99")).isEqualTo("32")
        assertThat(sanitize(SettingsKeys.LYRICS_FONT_SIZE, "l")).isEqualTo("20")
        assertThat(sanitize(SettingsKeys.MINIMUM_DURATION_SECONDS, "-5")).isEqualTo("0")
    }

    @Test
    fun `float sliders reject non-finite values`() {
        assertThat(sanitize("audio.rgPreampDb", "NaN")).isEqualTo("0.0")
        assertThat(sanitize("audio.rgPreampDb", "40")).isEqualTo("15.0")
    }

    @Test
    fun `toggles and dropdowns fall back to defaults`() {
        assertThat(sanitize("playback.gapless", "yes")).isEqualTo("true")
        assertThat(sanitize("audio.replayGainMode", "loud")).isEqualTo("smart")
    }

    @Test
    fun `lyrics font size parses legacy letters and clamps`() {
        assertThat(LyricsFontSize.parseSp("s")).isEqualTo(14)
        assertThat(LyricsFontSize.parseSp("M")).isEqualTo(16)
        assertThat(LyricsFontSize.parseSp("xl")).isEqualTo(24)
        assertThat(LyricsFontSize.parseSp("28")).isEqualTo(28)
        assertThat(LyricsFontSize.parseSp("8")).isEqualTo(12)
        assertThat(LyricsFontSize.parseSp("junk")).isEqualTo(16)
    }
}
