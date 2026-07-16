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

    private fun parseLibrary(raw: String): List<ReverbPreset> {
        if (raw.isBlank() || raw == "null") return ReverbPreset.builtins()
        return try {
            ensureBuiltins(json.decodeFromString(ListSerializer(ReverbPreset.serializer()), raw))
        } catch (_: Throwable) {
            ReverbPreset.builtins()
        }
    }

    private fun parseWorking(raw: String): ReverbPreset {
        if (raw.isBlank() || raw == "null") {
            return ReverbPreset.builtins().first { it.id == "studio" }
                .copy(id = "working", builtIn = false, name = "Working")
        }
        return try {
            json.decodeFromString(ReverbPreset.serializer(), raw)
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
