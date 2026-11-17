package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.model.ReverbPreset
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * JSON-backed reverb preset library + working params (§19.5).
 *
 * - [LIBRARY_KEY] (`reverb.library`) — named presets (seeded Room…Cathedral)
 * - [WORKING_KEY] (`reverb.params`) — live editor / active params when no profile bind
 */
@Singleton
class ReverbPresetStore @Inject constructor(
    private val settings: SettingsRepository,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observeLibrary(): Flow<List<ReverbPreset>> =
        settings.observeValue(LIBRARY_KEY).map { parseLibrary(it) }

    fun observeWorking(): Flow<ReverbPreset> =
        settings.observeValue(WORKING_KEY).map { parseWorking(it) }

    suspend fun getLibrary(): List<ReverbPreset> = observeLibrary().first()

    suspend fun getWorking(): ReverbPreset = observeWorking().first()

    suspend fun getById(id: String): ReverbPreset? =
        getLibrary().firstOrNull { it.id.equals(id, ignoreCase = true) }
            ?: getLibrary().firstOrNull { it.name.equals(id, ignoreCase = true) }

    suspend fun saveLibrary(presets: List<ReverbPreset>) {
        settings.setValue(
            LIBRARY_KEY,
            json.encodeToString(ListSerializer(ReverbPreset.serializer()), presets),
        )
    }

    suspend fun saveWorking(preset: ReverbPreset) {
        settings.setValue(
            WORKING_KEY,
            json.encodeToString(ReverbPreset.serializer(), preset.copy(name = preset.name.ifBlank { "Working" })),
        )
    }

    suspend fun upsert(preset: ReverbPreset) {
        val list = getLibrary().toMutableList()
        val idx = list.indexOfFirst { it.id.equals(preset.id, true) }
        if (idx >= 0) list[idx] = preset else list.add(preset)
        saveLibrary(ensureBuiltins(list))
    }

    suspend fun remove(id: String) {
        val p = getById(id)
        if (p?.builtIn == true) return
        saveLibrary(ensureBuiltins(getLibrary().filterNot { it.id.equals(id, true) }))
    }

    suspend fun loadIntoWorking(id: String): Boolean {
        val p = getById(id) ?: return false
        saveWorking(p.copy(id = "working", builtIn = false, name = p.name))
        return true
    }

    /**
     * §4.1 R4.1-08 / §12: rewrites `reverb.library` and `reverb.params` payloads that still carry
     * the legacy 0–1 damping (no `dampingHz`) or a stale built-in copy, so stored values match
     * what [observeLibrary] / [observeWorking] already serve. Idempotent; true when it wrote.
     */
    suspend fun migrateLegacyStorage(): Boolean {
        var wrote = false
        val rawLibrary = settings.observeValue(LIBRARY_KEY).first()
        if (!rawLibrary.isBlank() && rawLibrary != "null") {
            val stored = runCatching {
                json.decodeFromString(ListSerializer(ReverbPreset.serializer()), rawLibrary)
            }.getOrNull()
            if (stored != null) {
                val normalized = normalizeLibrary(stored)
                if (normalized != stored) {
                    saveLibrary(normalized)
                    wrote = true
                }
            }
        }
        val rawWorking = settings.observeValue(WORKING_KEY).first()
        if (!rawWorking.isBlank() && rawWorking != "null") {
            val stored = runCatching { json.decodeFromString(ReverbPreset.serializer(), rawWorking) }.getOrNull()
            if (stored != null && stored.dampingHz == null) {
                settings.setValue(WORKING_KEY, json.encodeToString(ReverbPreset.serializer(), stored.migrated()))
                wrote = true
            }
        }
        return wrote
    }

    private fun parseLibrary(raw: String): List<ReverbPreset> {
        if (raw.isBlank() || raw == "null") return ReverbPreset.builtins()
        return try {
            normalizeLibrary(json.decodeFromString(ListSerializer(ReverbPreset.serializer()), raw))
        } catch (_: Throwable) {
            ReverbPreset.builtins()
        }
    }

    /**
     * Built-ins are read-only (R12-12, R19.5-01): a stored built-in copy is replaced by the
     * canonical preset (so the legacy "size 1.0 where absent" rule never shrinks Hall/Cathedral).
     * User presets get their legacy damping migrated (R4.1-08).
     */
    private fun normalizeLibrary(list: List<ReverbPreset>): List<ReverbPreset> {
        val canonical = ReverbPreset.builtins().associateBy { it.id.lowercase() }
        return ensureBuiltins(
            list.map { preset ->
                if (preset.builtIn) canonical[preset.id.lowercase()] ?: preset.migrated() else preset.migrated()
            },
        )
    }

    private fun parseWorking(raw: String): ReverbPreset {
        if (raw.isBlank() || raw == "null") {
            return ReverbPreset.builtins().first { it.id == "studio" }
                .copy(id = "working", builtIn = false, name = "Working")
        }
        return try {
            json.decodeFromString(ReverbPreset.serializer(), raw).migrated()
        } catch (_: Throwable) {
            ReverbPreset.builtins().first { it.id == "studio" }
                .copy(id = "working", builtIn = false, name = "Working")
        }
    }

    private fun ensureBuiltins(list: List<ReverbPreset>): List<ReverbPreset> {
        if (list.isEmpty()) return ReverbPreset.builtins()
        val keys = list.map { it.id.lowercase() }.toSet()
        val missing = ReverbPreset.builtins().filter { it.id.lowercase() !in keys }
        return if (missing.isEmpty()) list else list + missing
    }

    companion object {
        const val LIBRARY_KEY = "reverb.library"
        /** Registry editor key — stores working params JSON. */
        const val WORKING_KEY = "reverb.params"
    }
}
