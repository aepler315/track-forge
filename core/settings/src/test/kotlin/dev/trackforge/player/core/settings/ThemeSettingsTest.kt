package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §18.8 [R18.8-01] / §19.8 theme rows (BN-265). */
class ThemeSettingsTest {

    @Test
    fun `system follows the device, light and dark override it`() {
        assertThat(ThemeSettings.resolve("system", "false", "true", systemDark = true, sdkInt = 34).dark).isTrue()
        assertThat(ThemeSettings.resolve("system", "false", "true", systemDark = false, sdkInt = 34).dark).isFalse()
        assertThat(ThemeSettings.resolve("light", "false", "true", systemDark = true, sdkInt = 34).dark).isFalse()
        assertThat(ThemeSettings.resolve("dark", "false", "true", systemDark = false, sdkInt = 34).dark).isTrue()
        // Registry default ("") and unknown values behave as System.
        assertThat(ThemeSettings.resolve("", "", "", systemDark = true, sdkInt = 34).dark).isTrue()
    }

    @Test
    fun `AMOLED applies to dark only`() {
        assertThat(ThemeSettings.resolve("dark", "true", "true", systemDark = false, sdkInt = 34).amoled).isTrue()
        assertThat(ThemeSettings.resolve("light", "true", "true", systemDark = true, sdkInt = 34).amoled).isFalse()
        assertThat(ThemeSettings.resolve("system", "true", "true", systemDark = false, sdkInt = 34).amoled).isFalse()
        assertThat(ThemeSettings.resolve("dark", "false", "true", systemDark = false, sdkInt = 34).amoled).isFalse()
    }

    @Test
    fun `dynamic color is on by default from API 31 and can be turned off`() {
        assertThat(ThemeSettings.resolve("system", "false", "true", systemDark = false, sdkInt = 31).dynamic).isTrue()
        assertThat(ThemeSettings.resolve("system", "false", "", systemDark = false, sdkInt = 33).dynamic).isTrue()
        assertThat(ThemeSettings.resolve("system", "false", "true", systemDark = false, sdkInt = 30).dynamic).isFalse()
        assertThat(ThemeSettings.resolve("system", "false", "false", systemDark = false, sdkInt = 34).dynamic).isFalse()
    }
}
