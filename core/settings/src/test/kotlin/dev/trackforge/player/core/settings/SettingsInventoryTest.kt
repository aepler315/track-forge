package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.io.File

/**
 * §21.3 [R21.3-42] / §0.1 [R0.1-06] / §19 [R19-01] settings inventory test.
 *
 * `docs/settings-inventory.json` lists every registry key (plus the §19 internal keys) with its
 * section, the §19 table row it implements, type, default, range/step, options and availability.
 * This test fails when:
 * - a registry key is missing from the inventory, or the inventory has a key the registry lacks;
 * - any key differs in section, type, default, range, step, options or availability;
 * - a §19 table row in `trackforge-design-plan.md` has neither an inventory key nor a recorded
 *   disposition (editor payloads, per-item values stored with their entity, removed rows);
 * - an inventory key or disposition names a §19 row that the plan does not have.
 *
 * The plan-row half is what keeps the inventory honest: a row added to §19 fails here until it
 * gets a key or a disposition. To refresh the derived fields after a registry change, run the
 * unit tests with `TF_WRITE_SETTINGS_INVENTORY=1` (rewrites the file, keeping every hand-written
 * `planRow` and disposition), review the diff, and commit it.
 */
class SettingsInventoryTest {

    private val json = Json { prettyPrint = true }

    @Test
    fun `registry equals the settings inventory exactly`() {
        val inventory = readInventory()
        val expected = registryEntries()
        val actual = inventory.keys
        val missing = expected.keys - actual.keys
        val extra = actual.keys - expected.keys
        assertWithMessage("registry keys missing from docs/settings-inventory.json").that(missing).isEmpty()
        assertWithMessage("inventory keys the registry does not declare").that(extra).isEmpty()
        val diffs = expected.mapNotNull { (key, derived) ->
            val stored = actual[key] ?: return@mapNotNull null
            val changed = DERIVED_FIELDS.filter { f -> f in derived && stored[f].normalized() != derived[f].normalized() }
            if (changed.isEmpty()) null else "$key: " + changed.joinToString { f -> "$f ${stored[f]} != ${derived[f]}" }
        }
        assertWithMessage("inventory entries that differ from the registry").that(diffs).isEmpty()
    }

    @Test
    fun `every section 19 table row maps to a key or a recorded disposition`() {
        val planRows = planRows()
        // Guards the table parser itself (v1.1 has 199 rows across §19.1–§19.16).
        assertThat(planRows.size).isAtLeast(190)
        val inventory = readInventory()
        val referenced = inventory.keys.values.mapNotNull { e ->
            val row = e["planRow"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            e["section"]!!.jsonPrimitive.content to row
        }.toSet() + inventory.dispositions.map { d ->
            d["section"]!!.jsonPrimitive.content to d["planRow"]!!.jsonPrimitive.content
        }.toSet()
        val unmapped = planRows - referenced
        assertWithMessage("§19 rows with no inventory key or disposition").that(unmapped).isEmpty()
        val stale = referenced - planRows
        assertWithMessage("inventory rows that §19 does not have").that(stale).isEmpty()
    }

    @Test
    fun `keys without a section 19 row are internal and name their source`() {
        val orphans = readInventory().keys.filter { (_, e) ->
            e["planRow"]?.jsonPrimitive?.contentOrNull == null
        }
        for ((key, e) in orphans) {
            assertWithMessage("$key has no planRow").that(e["type"]!!.jsonPrimitive.content).isEqualTo("internal")
            assertWithMessage("$key needs a source").that(e["source"]?.jsonPrimitive?.contentOrNull).isNotEmpty()
        }
    }

    @Test
    fun `every disposition says what covers the row`() {
        val keys = readInventory().keys.keys
        for (d in readInventory().dispositions) {
            val text = d["disposition"]!!.jsonPrimitive.content
            assertThat(text).isNotEmpty()
            // "payload of <key>" must name a real key.
            Regex("payload of ([A-Za-z.]+)").find(text)?.groupValues?.get(1)?.let { assertThat(keys).contains(it) }
        }
    }

    /** Regenerates the derived fields of the inventory (see the class KDoc). */
    @Test
    @EnabledIfEnvironmentVariable(named = "TF_WRITE_SETTINGS_INVENTORY", matches = "1")
    fun `write settings inventory`() {
        val file = inventoryFile()
        val old = if (file.exists()) readInventory() else Inventory(emptyMap(), emptyList())
        val planRows = planRows()
        val keys = buildJsonArray {
            for ((key, derived) in registryEntries()) {
                val prior = old.keys[key]
                val section = derived["section"]?.jsonPrimitive?.content
                val guessed = SettingsRegistry.get(key)?.title?.let { title ->
                    planRows.firstOrNull { it.first == section && it.second.equals(title, ignoreCase = true) }?.second
                }
                add(
                    buildJsonObject {
                        put("key", key)
                        put("planRow", prior?.get("planRow") ?: guessed?.let { JsonPrimitive(it) } ?: JsonPrimitive("TODO"))
                        prior?.get("source")?.let { put("source", it) }
                        for (f in DERIVED_FIELDS) put(f, derived[f] ?: prior?.get(f) ?: JsonPrimitive("internal"))
                    },
                )
            }
        }
        val root = buildJsonObject {
            put("format", "trackforge.settings-inventory")
            put("version", 1)
            put("plan", "trackforge-design-plan.md v1.1 §19")
            put(
                "note",
                "Checked by core:settings SettingsInventoryTest (R21.3-42). Derived fields are rewritten with " +
                    "TF_WRITE_SETTINGS_INVENTORY=1; planRow, source and dispositions are hand-kept.",
            )
            put("keys", keys)
            put("dispositions", JsonArray(old.dispositions))
        }
        file.writeText(json.encodeToString(JsonObject.serializer(), root) + "\n")
    }

    // --- helpers -----------------------------------------------------------------------------

    private data class Inventory(val keys: Map<String, JsonObject>, val dispositions: List<JsonObject>)

    private fun readInventory(): Inventory {
        val root = Json.parseToJsonElement(inventoryFile().readText()).jsonObject
        val keys = root["keys"]!!.jsonArray.map { it.jsonObject }
        val byKey = keys.associateBy { it["key"]!!.jsonPrimitive.content }
        assertWithMessage("duplicate keys in the inventory").that(byKey.size).isEqualTo(keys.size)
        return Inventory(byKey, root["dispositions"]?.jsonArray?.map { it.jsonObject }.orEmpty())
    }

    /** The registry's view of every key, in registry order, internal keys last. */
    private fun registryEntries(): Map<String, JsonObject> {
        val out = linkedMapOf<String, JsonObject>()
        for (def in SettingsRegistry.all) {
            out[def.key] = buildJsonObject {
                put("section", "19.${def.section.order + 1}")
                put("type", typeName(def))
                put("default", def.defaultValue)
                put(
                    "range",
                    def.intRange?.let { JsonPrimitive("${it.first}..${it.last}") }
                        ?: def.floatRange?.let { JsonPrimitive("${it.start}..${it.endInclusive}") }
                        ?: JsonNull,
                )
                put(
                    "step",
                    when {
                        def.intRange != null -> JsonPrimitive(def.intStep.toString())
                        def.floatRange != null -> JsonPrimitive(def.floatStep.toString())
                        else -> JsonNull
                    },
                )
                put(
                    "options",
                    if (def.options.isEmpty()) JsonNull else buildJsonArray { def.options.forEach { add(JsonPrimitive(it.value)) } },
                )
                put("availability", availabilityName(def.availability))
            }
        }
        for (key in SettingsRegistry.internal) {
            // An internal key's section (the §19 row or plan section that declares it) is hand-kept.
            out[key] = buildJsonObject {
                put("type", "internal")
                put("default", SettingsRegistry.internalDefaults[key].orEmpty())
                put("range", JsonNull)
                put("step", JsonNull)
                put("options", JsonNull)
                put("availability", "internal")
            }
        }
        return out
    }

    private fun typeName(def: SettingDefinition): String = when {
        def.secret -> "secret"
        def.sessionOnly -> "session-toggle"
        else -> def.type.name.lowercase().replace('_', '-')
    }

    private fun availabilityName(a: SettingAvailability): String = when (a) {
        SettingAvailability.Available -> "available"
        SettingAvailability.Deferred -> "deferred"
        is SettingAvailability.Planned -> "planned(${a.milestone})"
    }

    private fun JsonElement?.normalized(): String = when (this) {
        null, JsonNull -> "null"
        else -> toString()
    }

    /** (section, Setting cell) of every row in the §19.1–§19.16 tables. */
    private fun planRows(): Set<Pair<String, String>> {
        val heading = Regex("""^###\s+(19\.\d+)\s""")
        var section: String? = null
        val rows = linkedSetOf<Pair<String, String>>()
        for (line in planFile().readLines()) {
            if (line.startsWith("## ") || line.startsWith("### ")) {
                section = heading.find(line)?.groupValues?.get(1)
                continue
            }
            val s = section ?: continue
            if (!line.startsWith("|")) continue
            val cell = line.trim().removePrefix("|").substringBefore("|").trim()
            if (cell.isEmpty() || cell == "Setting" || cell.all { it == '-' }) continue
            rows += s to cell
        }
        return rows
    }

    private fun inventoryFile() = File(projectRoot(), "docs/settings-inventory.json")

    private fun planFile() = File(projectRoot(), "trackforge-design-plan.md")

    private fun projectRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return requireNotNull(dir) { "project root not found" }
    }

    private companion object {
        val DERIVED_FIELDS = listOf("section", "type", "default", "range", "step", "options", "availability")
    }
}
