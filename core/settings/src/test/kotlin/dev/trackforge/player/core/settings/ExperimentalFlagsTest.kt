package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** §19.15 Experimental flags (BN-266): empty at launch; unknown ids never switch anything on. */
class ExperimentalFlagsTest {
    private val sample = listOf(ExperimentalFlags.Flag("a", "A", "first"), ExperimentalFlags.Flag("b", "B", "second"))

    @Test
    fun `empty at launch`() {
        assertThat(ExperimentalFlags.KNOWN).isEmpty()
        assertThat(ExperimentalFlags.enabled("""["anything"]""")).isEmpty()
        assertThat(SettingsRegistry.require(ExperimentalFlags.KEY).type).isEqualTo(SettingControlType.EDITOR)
    }

    @Test
    fun `round trip keeps known ids and drops unknown or malformed ones`() {
        val raw = ExperimentalFlags.encode(setOf("b", "a"))
        assertThat(raw).isEqualTo("""["a","b"]""")
        assertThat(ExperimentalFlags.enabled(raw, sample)).containsExactly("a", "b")
        assertThat(ExperimentalFlags.enabled("""["a","zzz"]""", sample)).containsExactly("a")
        assertThat(ExperimentalFlags.enabled("", sample)).isEmpty()
        assertThat(ExperimentalFlags.enabled("not json", sample)).isEmpty()
        assertThat(ExperimentalFlags.isOn("""["b"]""", "b", sample)).isTrue()
        assertThat(ExperimentalFlags.isOn("""["b"]""", "a", sample)).isFalse()
    }
}
