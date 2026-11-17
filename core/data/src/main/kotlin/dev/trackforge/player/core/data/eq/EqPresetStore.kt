package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.engine.audio.EqBand
import dev.trackforge.player.engine.audio.EqBandType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * JSON-backed EQ preset library + working band-editor state (§19.5).
 *
 * - [LIBRARY_KEY] (`eq.presets`) — list of named presets (import/export .wseq / AutoEq)
 * - [WORKING_KEY] (`eq.bandEditor`) — live editor state applied when no profile binding
 */
@Singleton
class EqPresetStore @Inject constructor(
    private val settings: SettingsRepository,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observeLibrary(): Flow<List<EqPreset>> =
        settings.observeValue(LIBRARY_KEY).map { parseLibrary(it) }

    fun observeWorking(): Flow<EqPreset> =
        settings.observeValue(WORKING_KEY).map { parseWorking(it) }

    suspend fun getLibrary(): List<EqPreset> = observeLibrary().first()

    suspend fun getWorking(): EqPreset = observeWorking().first()

    suspend fun getById(id: String): EqPreset? =
        getLibrary().firstOrNull { it.id.equals(id, ignoreCase = true) }
            ?: getLibrary().firstOrNull { it.name.equals(id, ignoreCase = true) }

    suspend fun saveLibrary(presets: List<EqPreset>) {
        val encoded = json.encodeToString(ListSerializer(EqPreset.serializer()), presets)
        settings.setValue(LIBRARY_KEY, encoded)
    }

    suspend fun saveWorking(preset: EqPreset) {
        val encoded = json.encodeToString(EqPreset.serializer(), preset.copy(name = preset.name.ifBlank { "Working" }))
        settings.setValue(WORKING_KEY, encoded)
    }

    suspend fun upsert(preset: EqPreset) {
        val list = getLibrary().toMutableList()
        val idx = list.indexOfFirst { it.id.equals(preset.id, true) }
        if (idx >= 0) list[idx] = preset else list.add(preset)
        saveLibrary(list)
    }

    suspend fun remove(id: String) {
        val list = getLibrary().filterNot { it.id.equals(id, ignoreCase = true) }
        saveLibrary(ensureFlat(list))
    }

    suspend fun loadIntoWorking(id: String): Boolean {
        val p = getById(id) ?: return false
        saveWorking(p.copy(id = "working", builtIn = false, name = p.name))
        return true
    }

    fun exportWseq(preset: EqPreset): String = WseqCodec.encode(preset)

    /** Hardened `.wseq` import (§20 [R20-17]); null when the file is rejected. */
    fun importWseq(raw: String): EqPreset? = (WseqCodec.decode(raw) as? WseqCodec.Result.Ok)?.preset

    /** Hardened `.wseq` import with the rejection message or clamp warnings. */
    fun importWseqResult(raw: String): WseqCodec.Result = WseqCodec.decode(raw)

    /** Resolve bands for the DSP path: profile binding → working set. */
    suspend fun resolveForPlayback(eqPresetId: String?): EqPreset? {
        if (!eqPresetId.isNullOrBlank()) {
            getById(eqPresetId)?.let { return it }
        }
        return getWorking()
    }

    private fun parseLibrary(raw: String): List<EqPreset> {
        if (raw.isBlank() || raw == "null") return listOf(EqPreset.flat())
        return try {
            val list = json.decodeFromString(ListSerializer(EqPreset.serializer()), raw)
            ensureFlat(list)
        } catch (_: Throwable) {
            listOf(EqPreset.flat())
        }
    }

    private fun parseWorking(raw: String): EqPreset {
        if (raw.isBlank() || raw == "null") {
            return EqPreset(id = "working", name = "Working", bands = defaultTenBand())
        }
        return try {
            json.decodeFromString(EqPreset.serializer(), raw)
        } catch (_: Throwable) {
            EqPreset(id = "working", name = "Working", bands = defaultTenBand())
        }
    }

    private fun ensureFlat(list: List<EqPreset>): List<EqPreset> {
        if (list.any { it.id == "flat" || it.name.equals("Flat", true) }) return list
        return listOf(EqPreset.flat()) + list
    }

    companion object {
        const val LIBRARY_KEY = "eq.presets"
        const val WORKING_KEY = "eq.bandEditor"

        fun defaultTenBand(): List<EqBandSpec> {
            // Common graphic-ish starting points (all flat gain).
            val freqs = listOf(32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
            return freqs.map { f ->
                EqBandSpec(type = "Peak", freqHz = f, gainDb = 0f, q = 1.4f, enabled = true)
            }
        }

        fun toEngineBands(bands: List<EqBandSpec>): List<EqBand> =
            bands.take(16).map { b ->
                EqBand(
                    type = parseType(b.type),
                    freqHz = b.freqHz.coerceIn(10f, 24_000f),
                    gainDb = b.gainDb.coerceIn(-18f, 18f),
                    q = b.q.coerceIn(0.1f, 10f),
                    enabled = b.enabled,
                )
            }

        /**
         * Stored label → engine type. Shares [EqResponse.parseType] so the band editor's curve and
         * the engine always agree on a label (unknown labels play, and draw, as Peak).
         */
        fun parseType(raw: String): EqBandType = when (EqResponse.parseType(raw)) {
            EqResponse.Type.LowShelf -> EqBandType.LowShelf
            EqResponse.Type.HighShelf -> EqBandType.HighShelf
            EqResponse.Type.LowPass -> EqBandType.LowPass
            EqResponse.Type.HighPass -> EqBandType.HighPass
            EqResponse.Type.Notch -> EqBandType.Notch
            EqResponse.Type.Bypass -> EqBandType.Bypass
            EqResponse.Type.Peak, null -> EqBandType.Peak
        }

        fun typeLabel(type: EqBandType): String = when (type) {
            EqBandType.Peak -> "Peak"
            EqBandType.LowShelf -> "LowShelf"
            EqBandType.HighShelf -> "HighShelf"
            EqBandType.LowPass -> "LowPass"
            EqBandType.HighPass -> "HighPass"
            EqBandType.Notch -> "Notch"
            EqBandType.Bypass -> "Bypass"
        }
    }
}
