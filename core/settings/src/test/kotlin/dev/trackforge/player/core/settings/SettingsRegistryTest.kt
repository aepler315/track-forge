package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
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

    /** M2-A4 (BN-449): each key is held back by exactly one area file or the later-milestone map. */
    @Test
    fun `availability areas are disjoint and name only registry keys`() {
        val keys = SettingsRegistry.all.map { it.key }.toSet()
        val seen = mutableMapOf<String, String>()
        val lists = SettingsAvailability.areas + ("later" to SettingsAvailability.later)
        for ((area, map) in lists) {
            for (key in map.keys) {
                assertWithMessage("$key is in $area and ${seen[key]}").that(seen.put(key, area)).isNull()
                assertWithMessage("$key ($area) is not a registry key").that(keys).contains(key)
            }
        }
        assertThat(SettingsAvailability.areas.keys).containsExactly(
            "Search", "LibraryUi", "Variants", "Art", "Lyrics", "Tags", "StatsHistory", "Privacy", "Devices", "AutoWidgets",
        ).inOrder()
        // Area files hold M2 rows only; M3/M4/deferred rows stay in SettingsAvailability.later.
        for ((area, map) in SettingsAvailability.areas) {
            for ((key, a) in map) assertWithMessage("$key in $area").that(a).isEqualTo(SettingAvailability.Planned("M2"))
        }
    }

    /** §19 M2 inventory pass (M2-A4): the rows the brief lists exist with their §19 shape. */
    @Test
    fun `M2 inventory rows are declared`() {
        fun def(key: String) = SettingsRegistry.require(key)
        assertThat(def(SettingsKeys.IGNORE_ARTICLES).section).isEqualTo(SettingsSection.INTERFACE)
        assertThat(def(SettingsKeys.IGNORE_ARTICLES).defaultValue).isEqualTo("true")
        assertThat(def(SettingsKeys.DETECT_STEM_PACKS).defaultValue).isEqualTo("true")
        assertThat(def(SettingsKeys.VARIANT_OFFSET_NUDGE_MS).intRange).isEqualTo(-2000..2000)
        assertThat(def(SettingsKeys.VARIANT_OFFSET_NUDGE_MS).availability).isEqualTo(SettingAvailability.Planned("M3"))
        assertThat(def(SettingsKeys.CLEAR_HISTORY).type).isEqualTo(SettingControlType.ACTION)
        assertThat(SettingsRegistry.isInternal(SettingsKeys.HISTORY_CLEARED_BEFORE)).isTrue()
        assertThat(SettingsRegistry.isInternal(SettingsKeys.STATS_ROLLUP_WATERMARK)).isTrue()
        assertThat(SettingsRegistry.isInternal(SettingsKeys.RECENT_SEARCH_QUERIES)).isTrue()
        assertThat(def(SettingsKeys.PRIVACY_BLOCK_SCREENSHOTS).defaultValue).isEqualTo("false")
        assertThat(def(SettingsKeys.PRIVACY_REVEAL_DURATION).options.map { it.value })
            .containsExactly("until_close", "5", "15", "60").inOrder()
        assertThat(def("privacy.threatModelInfo").type).isEqualTo(SettingControlType.INFO)
        assertThat(def("stats.scrobbleEligibilityInfo").availability).isEqualTo(SettingAvailability.Planned("M4"))
        assertThat(def("stats.scrobbleVariants").availability).isEqualTo(SettingAvailability.Planned("M4"))
        assertThat(def("ui.lockScreenArt").title).isEqualTo("Artwork on system surfaces")
        assertThat(def(SettingsKeys.DENSITY).title).isEqualTo("Per-view density")
    }

    /** §19.10 [R19.10-06]: tag backups are unconditional; the toggle became an info row. */
    @Test
    fun `tag backup toggle is removed and replaced by an always-on info row`() {
        assertThat(SettingsRegistry.isRemoved("meta.backupTagsBeforeWrite")).isTrue()
        assertThat(SettingsRegistry.get("meta.backupTagsBeforeWrite")).isNull()
        assertThat(SettingsRegistry.require("meta.backupTagsInfo").type).isEqualTo(SettingControlType.INFO)
        assertThat(SettingsRegistry.purgeOnUpgrade).contains("meta.backupTagsBeforeWrite")
    }

    /** §14 [R14-18]: the exclusions info row states EXCL_STATS is a reversible query-time filter. */
    @Test
    fun `stats exclusions info states the reversible query-time filter`() {
        val summary = SettingsRegistry.require("stats.exclusionsInfo").summary!!
        assertThat(summary).contains("still recorded")
        assertThat(summary).contains("not recoverable")
        assertThat(summary).doesNotContain("write no play events")
    }

    /** §19 [R19-04] / [R19.10-01]: key and token rows are secrets. */
    @Test
    fun `every key and token row is a secret`() {
        assertThat(SettingsRegistry.secretKeys).containsExactly(
            SettingsKeys.DISCOGS_TOKEN, SettingsKeys.MUSIXMATCH_KEY,
            "stats.listenBrainzToken", "stats.lastfmKey", "stats.lastfmSecret",
        )
        for (key in SettingsRegistry.secretKeys) assertThat(SettingsJson.isExportable(SettingsRegistry.require(key))).isFalse()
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
        // The per-area availability files hold key literals too; a key flipped there must not
        // count as its own consumer (M2-A4 split, BN-449).
        val sources = root.walkTopDown()
            .onEnter { it.name !in setOf("build", ".gradle", ".git", ".claude", "test", "androidTest", "availability") }
            .filter {
                it.isFile && it.extension == "kt" && it.name !in excluded && !it.name.endsWith("Availability.kt") &&
                    it.path.contains("src${File.separator}main")
            }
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
