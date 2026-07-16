package dev.trackforge.player.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Parametric EQ preset (§8.1 / §10 / §19.5).
 *
 * Persisted as JSON under settings (library + working set). Interchange `.wseq`
 * uses [WseqEnvelope] with this payload.
 */
@Serializable
data class EqPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val preampDb: Float = 0f,
    val bands: List<EqBandSpec> = emptyList(),
    val builtIn: Boolean = false,
) {
    companion object {
        fun flat(name: String = "Flat"): EqPreset = EqPreset(
            id = "flat",
            name = name,
            preampDb = 0f,
            bands = emptyList(),
            builtIn = true,
        )
    }
}

@Serializable
data class EqBandSpec(
    /** Peak, LowShelf, HighShelf, LowPass, HighPass, Notch, Bypass */
    val type: String = "Peak",
    val freqHz: Float = 1000f,
    val gainDb: Float = 0f,
    val q: Float = 1f,
    val enabled: Boolean = true,
)

/** `.wseq` interchange envelope (§21). */
@Serializable
data class WseqEnvelope(
    val format: String = "wseq",
    val version: Int = 1,
    val payload: EqPreset,
)
