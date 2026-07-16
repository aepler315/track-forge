package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import java.util.UUID

/**
 * Parses AutoEq parametric text (§10):
 * ```
 * Preamp: -6.4 dB
 * Filter 1: ON PK Fc 105 Hz Gain -3.3 dB Q 0.70
 * Filter 2: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70
 * ```
 */
object AutoEqImporter {

    private val preampRe = Regex(
        """(?i)preamp\s*:\s*([+-]?\d+(?:\.\d+)?)\s*dB""",
    )
    private val filterRe = Regex(
        """(?i)filter\s+\d+\s*:\s*(ON|OFF)\s+(\w+)\s+Fc\s+([+-]?\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB\s+Q\s+([+-]?\d+(?:\.\d+)?)""",
    )

    data class Result(
        val preset: EqPreset,
        val parsedFilters: Int,
        val warnings: List<String> = emptyList(),
    )

    fun parse(text: String, name: String = "AutoEq import"): Result {
        val warnings = mutableListOf<String>()
        var preamp = 0f
        preampRe.find(text)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.let { preamp = it }

        val bands = mutableListOf<EqBandSpec>()
        for (match in filterRe.findAll(text)) {
            val on = match.groupValues[1].equals("ON", ignoreCase = true)
            val typeToken = match.groupValues[2]
            val fc = match.groupValues[3].toFloatOrNull() ?: continue
            val gain = match.groupValues[4].toFloatOrNull() ?: 0f
            val q = match.groupValues[5].toFloatOrNull() ?: 1f
            val type = mapType(typeToken)
            if (type == null) {
                warnings += "Unknown filter type: $typeToken"
                continue
            }
            bands += EqBandSpec(
                type = type,
                freqHz = fc.coerceIn(10f, 24_000f),
                gainDb = gain.coerceIn(-18f, 18f),
                q = q.coerceIn(0.1f, 10f),
                enabled = on,
            )
            if (bands.size >= 16) break
        }

        if (bands.isEmpty() && preamp == 0f) {
            warnings += "No Preamp or Filter lines recognized"
        }

        return Result(
            preset = EqPreset(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifBlank { "AutoEq import" },
                preampDb = preamp.coerceIn(-18f, 18f),
                bands = bands,
                builtIn = false,
            ),
            parsedFilters = bands.size,
            warnings = warnings,
        )
    }

    private fun mapType(token: String): String? = when (token.uppercase()) {
        "PK", "PEAK", "PEQ" -> "Peak"
        "LS", "LSC", "LSH", "LOWSHELF" -> "LowShelf"
        "HS", "HSC", "HSH", "HIGHSHELF" -> "HighShelf"
        "LP", "LPF", "LOWPASS" -> "LowPass"
        "HP", "HPF", "HIGHPASS" -> "HighPass"
        "NO", "NOTCH" -> "Notch"
        "BYPASS", "NONE" -> "Bypass"
        else -> null
    }
}
