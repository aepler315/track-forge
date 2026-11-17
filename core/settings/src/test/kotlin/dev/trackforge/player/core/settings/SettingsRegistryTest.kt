package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.io.File

class SettingsRegistryTest {

    @Test
    fun `every section from the inventory is present`() {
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
    fun `MIDI is deferred and rendered disabled`() {
        val midi = SettingsRegistry.require("advanced.midi")
        assertThat(midi.availability).isEqualTo(SettingAvailability.Deferred)
        assertThat(midi.enabled).isFalse()
        assertThat(midi.availability.label).isEqualTo("Deferred")
        assertThat(midi.section).isEqualTo(SettingsSection.ADVANCED)
    }

    @Test
    fun `visualizer value settings are planned for M4, not live no-op controls`() {
        val keys = listOf(
            "ui.ambientVisualizer", "viz.ambientOpacity", "viz.autoCycle", "viz.autoCycleIntervalSec",
            "viz.beatTransitions", "viz.fpsCap", "viz.resolutionScale", "viz.batterySaver", "viz.thermalFallback",
        )
        for (key in keys) {
            val def = SettingsRegistry.require(key)
            assertThat(def.availability).isEqualTo(SettingAvailability.Planned("M4"))
            assertThat(def.enabled).isFalse()
            assertThat(def.availability.label).isEqualTo("Arrives in M4")
        }
    }

    /** H3 (BN-263, BN-264): the M1 rows that now have consumers, and the honest M2 relabel. */
    @Test
    fun `engine stream options and about rows are available, the battery helper arrives in M2`() {
        for (key in listOf("audio.aaudioPerfMode", "audio.resamplerQuality", "audio.bufferSize", "about.licenses", "about.ffmpegNotice")) {
            assertThat(SettingsRegistry.require(key).availability).isEqualTo(SettingAvailability.Available)
        }
        assertThat(SettingsRegistry.require("audio.bufferSize").options.map { it.value })
            .containsExactly("auto", "1x", "2x", "4x", "8x").inOrder()
        val battery = SettingsRegistry.require("advanced.batteryOptimization")
        assertThat(battery.availability.label).isEqualTo("Arrives in M2")
        assertThat(battery.enabled).isFalse()
    }

    /** No row may still promise M1: M1 is the milestone being closed. */
    @Test
    fun `no registry row is labelled Arrives in M1`() {
        val stale = SettingsRegistry.all.filter { it.availability == SettingAvailability.Planned("M1") }.map { it.key }
        assertThat(stale).isEmpty()
    }

    @Test
    fun `availability overrides only name registry keys`() {
        val keys = SettingsRegistry.all.map { it.key }.toSet()
        assertThat(keys).containsAtLeastElementsIn(SettingsAvailability.overrides.keys)
    }

    @Test
    fun `sections appear in plan root order with About last`() {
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
            "About & licenses",
        ).inOrder()
    }

    @Test
    fun `removed settings are gone from the registry`() {
        for (key in SettingsRegistry.removed) {
            assertThat(SettingsRegistry.get(key)).isNull()
        }
        assertThat(SettingsRegistry.isRemoved("meta.geniusKey")).isTrue()
    }

    @Test
    fun `quick and full rescan are separate available rows`() {
        assertThat(SettingsRegistry.require("library.fullRescan").enabled).isTrue()
        assertThat(SettingsRegistry.require("library.quickRescan").availability)
            .isEqualTo(SettingAvailability.Available)
        assertThat(SettingsRegistry.require("library.quickRescan").title).isEqualTo("Quick rescan")
    }

    @Test
    fun `stem silence audit rows are kept per plan 19_1`() {
        assertThat(SettingsRegistry.require("library.stemSilenceThresholdDb").intRange).isEqualTo(-90..-20)
        assertThat(SettingsRegistry.require("library.stemSilenceMaxTrimSec").intRange).isEqualTo(1..300)
        assertThat(SettingsRegistry.require("library.stemSilenceScan").type).isEqualTo(SettingControlType.ACTION)
    }

    @Test
    fun `lyrics font size is an sp slider with legacy letter migration`() {
        val def = SettingsRegistry.require(SettingsKeys.LYRICS_FONT_SIZE)
        assertThat(def.type).isEqualTo(SettingControlType.SLIDER)
        assertThat(def.intRange).isEqualTo(12..32)
        assertThat(def.intStep).isEqualTo(2)
        assertThat(def.defaultValue).isEqualTo("16")
        assertThat(def.migrateValue("xl")).isEqualTo("24")
        assertThat(def.migrateValue("18")).isEqualTo("18")
    }

    @Test
    fun `library tabs editor is described as library views`() {
        val def = SettingsRegistry.require(LibraryTabs.KEY)
        assertThat(def.title).isEqualTo("Library views")
        assertThat(def.summary).doesNotContain("Queue,")
    }

    /**
     * §19 [R19-03] / §4 "No orphan settings": every available, value-bearing key must be read
     * somewhere outside the registry. Scans production Kotlin sources of the whole project for
     * the key literal or its [SettingsKeys] constant. Planned/deferred keys and INFO rows are
     * exempt; when this fails, either wire a consumer or mark the key planned in
     * [SettingsAvailability].
     */
    @Test
    fun `every available key has a consumer outside the registry`() {
        val root = projectRoot()
        val excluded = setOf("SettingsRegistry.kt", "SettingsAvailability.kt", "SettingsKeys.kt")
        val sources = root.walkTopDown()
            .onEnter { it.name !in setOf("build", ".gradle", ".git", ".claude", "test", "androidTest") }
            .filter { it.isFile && it.extension == "kt" && it.name !in excluded && it.path.contains("src${File.separator}main") }
            .map { it.readText() }
            .toList()
        assertThat(sources).isNotEmpty()
        val constantNames = SettingsKeys::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .associate { field -> (field.get(null) as String) to field.name }

        val orphans = SettingsRegistry.all
            .filter { it.enabled && it.type != SettingControlType.INFO }
            .filter { def ->
                val literal = "\"${def.key}\""
                val constant = constantNames[def.key]?.let { "SettingsKeys.$it" }
                sources.none { src -> literal in src || (constant != null && constant in src) }
            }
            .map { it.key }
        assertThat(orphans).isEmpty()
    }

    private fun projectRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "project root not found" }
    }
}
