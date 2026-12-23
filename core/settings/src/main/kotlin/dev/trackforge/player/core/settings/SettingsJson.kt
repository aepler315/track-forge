package dev.trackforge.player.core.settings

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * §4 registry-driven settings JSON export/import (backup "settings" component, §20).
 *
 * Export iterates the registry (value-holding types only) plus [SettingsRegistry.internal]:
 * `{"format":"trackforge.settings","version":1,"settings":{key:{"type":T,"value":"…"}},
 * "credentialsPresent":[…]}`. Values stay string-encoded exactly as stored, so a round trip is
 * lossless. Masked (secret) keys are never exported (R19-04); only their presence is recorded.
 *
 * Import validates every entry through [SettingsSanitizer] (via [SettingsRepository.setValue]);
 * unknown, removed, secret and non-value keys are rejected and reported.
 */
object SettingsJson {
    const val FORMAT = "trackforge.settings"
    const val VERSION = 1
    private const val INTERNAL_TYPE = "INTERNAL"

    private val json = Json { prettyPrint = true }

    private val valueTypes = setOf(
        SettingControlType.TOGGLE,
        SettingControlType.SLIDER,
        SettingControlType.DROPDOWN,
        SettingControlType.MULTI_SELECT,
        SettingControlType.LIST_EDITOR,
        SettingControlType.FOLDER_PICKER,
        SettingControlType.TEXT,
        // Editors persist their payload under their own key (profiles, presets, rules…).
        SettingControlType.EDITOR,
    )

    data class ImportResult(val applied: List<String>, val rejected: List<String>)

    fun isExportable(def: SettingDefinition): Boolean =
        def.type in valueTypes && !def.secret && !def.sessionOnly

    /**
     * [credentials] answers whether a `secret` key holds a value in the SecretStore (R19-04:
     * the export records only "credential present"); the settings table never holds secrets.
     */
    suspend fun export(
        repository: SettingsRepository,
        credentials: CredentialPresence = CredentialPresence.NONE,
    ): String {
        val present = mutableListOf<String>()
        val settings = buildJsonObject {
            for (def in SettingsRegistry.all) {
                if (def.secret) {
                    if (credentials.isPresent(def.key)) present += def.key
                    continue
                }
                if (!isExportable(def)) continue
                put(def.key, entry(def.type.name, repository.observeValue(def.key).first()))
            }
            for (key in SettingsRegistry.internal - SettingsRegistry.deviceLocal) {
                put(key, entry(INTERNAL_TYPE, repository.observeValue(key).first()))
            }
        }
        val root = buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("settings", settings)
            put("credentialsPresent", buildJsonArray { present.forEach { add(JsonPrimitive(it)) } })
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    suspend fun import(repository: SettingsRepository, raw: String): ImportResult {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return ImportResult(emptyList(), listOf("<document>"))
        val format = (root["format"] as? JsonPrimitive)?.content
        val settings = root["settings"] as? JsonObject
        if (format != FORMAT || settings == null) return ImportResult(emptyList(), listOf("<document>"))
        val applied = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        for ((key, element) in settings) {
            val value = ((element as? JsonObject)?.get("value") as? JsonPrimitive)?.takeIf { it.isString }?.content
            val def = SettingsRegistry.get(key)
            val accepted = when {
                value == null -> false
                SettingsRegistry.isRemoved(key) || key in SettingsRegistry.deviceLocal -> false
                SettingsRegistry.isInternal(key) -> true
                def == null -> false
                else -> isExportable(def)
            }
            if (!accepted) {
                rejected += key
                continue
            }
            repository.setValue(key, value!!)
            applied += key
        }
        return ImportResult(applied, rejected)
    }

    private fun entry(type: String, value: String) = buildJsonObject {
        put("type", type)
        put("value", value)
    }
}

/**
 * R19-04 / R4-15: answers "credential present" for a `secret` key without revealing it.
 * Implemented by the Keystore-backed SecretStore in core:data.
 */
fun interface CredentialPresence {
    suspend fun isPresent(key: String): Boolean

    companion object {
        val NONE = CredentialPresence { false }
    }
}
