package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SettingsRegistryTest {

    @Test
    fun `every section from the ratified inventory is present`() {
        val sections = SettingsRegistry.all.map { it.section }.toSet()
        assertThat(sections).containsExactlyElementsIn(SettingsSection.entries.toList())
    }

    @Test
    fun `registry has no duplicate keys`() {
        val keys = SettingsRegistry.all.map { it.key }
        assertThat(keys).containsNoDuplicates()
        assertThat(keys.size).isEqualTo(SettingsRegistry.all.size)
    }

    @Test
    fun `consumer keys are declared in the registry with matching defaults`() {
        assertThat(SettingsRegistry.require(SettingsKeys.RESPECT_NOMEDIA).defaultValue).isEqualTo("true")
        assertThat(SettingsRegistry.require(SettingsKeys.LENIENT_IGNORE_LEADING_TRACK_NUMBERS).defaultValue)
            .isEqualTo("false")
        assertThat(SettingsRegistry.require(SettingsKeys.STATS_COUNT_THRESHOLD_PERCENT).defaultValue)
            .isEqualTo("50")
        assertThat(SettingsRegistry.require(SettingsKeys.STATS_COUNT_THRESHOLD_MINUTES).defaultValue)
            .isEqualTo("4")
        assertThat(SettingsRegistry.require(SettingsKeys.INSTRUMENTAL_SUFFIXES).type)
            .isEqualTo(SettingControlType.LIST_EDITOR)
        assertThat(SettingsRegistry.require(SettingsKeys.WATCH_FOR_CHANGES).defaultValue).isEqualTo("true")
        assertThat(SettingsRegistry.require(SettingsKeys.VARIANT_MAPPING).defaultValue).isEqualTo("global")
        assertThat(SettingsRegistry.require(SettingsKeys.VARIANT_MAPPING).type)
            .isEqualTo(SettingControlType.DROPDOWN)
        assertThat(SettingsRegistry.require(SettingsKeys.MISSING_VARIANT_BEHAVIOR).defaultValue)
            .isEqualTo("fallback_main")
    }

    @Test
    fun `MIDI deferred entry is present and disabled`() {
        val midi = SettingsRegistry.require("advanced.midi")
        assertThat(midi.enabled).isFalse()
        assertThat(midi.section).isEqualTo(SettingsSection.ADVANCED)
    }

    @Test
    fun `sections appear in ratified root order`() {
        assertThat(SettingsSection.ordered.map { it.title }).containsExactly(
            "Library",
            "Variants & Stems",
            "Playback & Queue",
            "Audio Engine",
            "EQ & Reverb",
            "Practice",
            "Search",
            "Interface",
            "Visualizer",
            "Metadata, Lyrics & Online",
            "Stats",
            "Devices & Automation",
            "Privacy",
            "Backup",
            "Advanced",
        ).inOrder()
    }
}
