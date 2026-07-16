package dev.trackforge.player.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Plate reverb preset (§8.1 / §12 / §19.5).
 * Built-ins: Room / Studio / Hall / Plate / Cathedral.
 */
@Serializable
data class ReverbPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val decaySec: Float = 1.5f,
    val preDelayMs: Float = 20f,
    val damping: Float = 0.5f,
    val diffusion: Float = 0.7f,
    /** Wet amount 0…1. */
    val wet: Float = 0.25f,
    /** Dry amount 0…1. */
    val dry: Float = 1f,
    val wetLowCutHz: Float = 80f,
    val builtIn: Boolean = false,
) {
    companion object {
        fun builtins(): List<ReverbPreset> = listOf(
            ReverbPreset(
                id = "room",
                name = "Room",
                decaySec = 0.45f,
                preDelayMs = 8f,
                damping = 0.55f,
                diffusion = 0.55f,
                wet = 0.18f,
                dry = 1f,
                wetLowCutHz = 100f,
                builtIn = true,
            ),
            ReverbPreset(
                id = "studio",
                name = "Studio",
                decaySec = 0.9f,
                preDelayMs = 15f,
                damping = 0.45f,
                diffusion = 0.65f,
                wet = 0.2f,
                dry = 1f,
                wetLowCutHz = 80f,
                builtIn = true,
            ),
            ReverbPreset(
                id = "hall",
                name = "Hall",
                decaySec = 2.2f,
                preDelayMs = 30f,
                damping = 0.4f,
                diffusion = 0.75f,
                wet = 0.28f,
                dry = 1f,
                wetLowCutHz = 70f,
                builtIn = true,
            ),
            ReverbPreset(
                id = "plate",
                name = "Plate",
                decaySec = 1.6f,
                preDelayMs = 12f,
                damping = 0.35f,
                diffusion = 0.8f,
                wet = 0.3f,
                dry = 1f,
                wetLowCutHz = 90f,
                builtIn = true,
            ),
            ReverbPreset(
                id = "cathedral",
                name = "Cathedral",
                decaySec = 5.5f,
                preDelayMs = 45f,
                damping = 0.5f,
                diffusion = 0.85f,
                wet = 0.35f,
                dry = 0.95f,
                wetLowCutHz = 60f,
                builtIn = true,
            ),
        )
    }
}
