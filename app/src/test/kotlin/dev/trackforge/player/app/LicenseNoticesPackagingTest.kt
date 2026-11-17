package dev.trackforge.player.app

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.feature.settings.LicenseInventory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The About & licenses screen reads the inventory and licence texts from the app's merged assets
 * (§19.16, BN-195). This checks they reach the app, so the screen can show every entry the
 * build-time licence gate (`verify<Variant>Licences`) accepted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LicenseNoticesPackagingTest {
    private val assets = RuntimeEnvironment.getApplication().assets

    @Test
    fun `inventory and every listed licence text are packaged app assets`() {
        val json = assets.open(LicenseInventory.INVENTORY_ASSET).bufferedReader().use { it.readText() }
        val entries = LicenseInventory.parse(json)
        val shown = LicenseInventory.displayed(entries).map { it.name }
        assertThat(shown).containsAtLeast("FFmpeg", "libsoxr (SoX Resampler)", "TagLib", "Signalsmith Stretch", "Oboe", "AndroidX libraries")
        for (path in LicenseInventory.licenseTextPaths(entries)) {
            val text = assets.open(path).bufferedReader().use { it.readText() }
            assertThat(text).isNotEmpty()
        }
    }
}
