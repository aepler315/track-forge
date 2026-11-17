package dev.trackforge.player.core.model

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.pow

/**
 * Plate reverb preset (§8.1 / §12 / §19.5).
 * Built-ins: Room / Studio / Hall / Plate / Cathedral (§12 R12-12 table).
 *
 * Physical units (§12 R12-07): [size] 0.3–1.5 scales every diffuser/tank length, [dampingHz] is
 * the tank HF cutoff 1–20 kHz. Payloads written before §12 carry only the legacy 0–1 [damping]
 * and no size: they read as size 1.0 and `dampingHz = null`, and [migrated] fills the cutoff as
 * fc = 20 kHz × 0.05^d (§4.1 R4.1-08 `reverb.library` migration).
 */
@Serializable
data class ReverbPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val decaySec: Float = 1.5f,
    val preDelayMs: Float = 20f,
    /** Legacy 0–1 damping; read only to migrate payloads without [dampingHz]. */
    val damping: Float = 0.5f,
    val diffusion: Float = 0.7f,
    /** Wet amount 0…1. */
    val wet: Float = 0.25f,
    /** Dry amount 0…1. */
    val dry: Float = 1f,
    val wetLowCutHz: Float = 80f,
    val builtIn: Boolean = false,
    /** Size 0.3–1.5 (§12); absent in legacy payloads → 1.0. */
    val size: Float = DEFAULT_SIZE,
    /** Tank HF cutoff in Hz, 1–20 kHz (§12); null = legacy payload, derive from [damping]. */
    val dampingHz: Float? = null,
) {
    /** The HF cutoff to play: [dampingHz], else the legacy [damping] migrated per §12. */
    val effectiveDampingHz: Float get() = dampingHz ?: legacyDampingToHz(damping)

    /** This preset with [dampingHz] filled from the legacy [damping] when absent. */
    fun migrated(): ReverbPreset = if (dampingHz != null) this else copy(dampingHz = legacyDampingToHz(damping))

    companion object {
        const val DEFAULT_SIZE = 1f
        const val MIN_SIZE = 0.3f
        const val MAX_SIZE = 1.5f
        const val MIN_DAMPING_HZ = 1_000f
        const val MAX_DAMPING_HZ = 20_000f

        /** §12 / R4.1-08: legacy damping d (0–1) → fc = 20 kHz × 0.05^d, clamped to 1–20 kHz. */
        fun legacyDampingToHz(damping: Float): Float =
            (MAX_DAMPING_HZ * 0.05.pow(damping.coerceIn(0f, 1f).toDouble()).toFloat())
                .coerceIn(MIN_DAMPING_HZ, MAX_DAMPING_HZ)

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
                size = 0.5f,
                dampingHz = 3_900f,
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
                size = 0.7f,
                dampingHz = 5_200f,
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
                size = 1.2f,
                dampingHz = 6_000f,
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
                size = 1.0f,
                dampingHz = 7_000f,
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
                size = 1.5f,
                dampingHz = 4_500f,
            ),
        )
    }
}
