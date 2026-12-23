package dev.trackforge.player.app.nav

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Manifest-level rules of package M2-A2, read from the source files (Gradle runs unit tests in the
 * module directory):
 * - §18.0b [R18.0b-04]: predictive back is on (`enableOnBackInvokedCallback`).
 * - §18.0a [R18.0a-01]: no activity locks orientation, resizability or aspect ratio.
 * - §15 [R15-08] / §19.10 [R19.10-05]: cleartext is disabled app-wide by the network security
 *   config, with no domain exception.
 */
class AdaptiveManifestTest {

    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(File(path)).documentElement
    }

    private val manifest = parse("src/main/AndroidManifest.xml")
    private val application = manifest.getElementsByTagName("application").item(0) as Element

    @Test
    fun `predictive back is enabled for the application`() {
        assertThat(application.getAttributeNS(android, "enableOnBackInvokedCallback")).isEqualTo("true")
    }

    @Test
    fun `no activity locks orientation, resizability or aspect ratio`() {
        val activities = manifest.getElementsByTagName("activity")
        assertThat(activities.length).isAtLeast(1)
        for (i in 0 until activities.length) {
            val activity = activities.item(i) as Element
            val name = activity.getAttributeNS(android, "name")
            assertWithMessage("$name screenOrientation").that(activity.hasAttributeNS(android, "screenOrientation")).isFalse()
            assertWithMessage("$name resizeableActivity").that(activity.getAttributeNS(android, "resizeableActivity")).isNotEqualTo("false")
            assertWithMessage("$name maxAspectRatio").that(activity.hasAttributeNS(android, "maxAspectRatio")).isFalse()
            assertWithMessage("$name minAspectRatio").that(activity.hasAttributeNS(android, "minAspectRatio")).isFalse()
        }
        assertThat(application.getAttributeNS(android, "resizeableActivity")).isNotEqualTo("false")
    }

    @Test
    fun `cleartext traffic is disabled app-wide`() {
        assertThat(application.getAttributeNS(android, "networkSecurityConfig"))
            .isEqualTo("@xml/network_security_config")
        assertThat(application.getAttributeNS(android, "usesCleartextTraffic")).isNotEqualTo("true")
        val config = parse("src/main/res/xml/network_security_config.xml")
        val base = config.getElementsByTagName("base-config").item(0) as Element
        assertThat(base.getAttribute("cleartextTrafficPermitted")).isEqualTo("false")
        val domains = config.getElementsByTagName("domain-config")
        for (i in 0 until domains.length) {
            assertThat((domains.item(i) as Element).getAttribute("cleartextTrafficPermitted")).isNotEqualTo("true")
        }
    }
}
