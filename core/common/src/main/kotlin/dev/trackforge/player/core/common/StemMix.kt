package dev.trackforge.player.core.common

import kotlin.math.pow

/**
 * Per-stem mixer math (§10). Precedence is applied by the caller when building
 * [lanes]; this only turns mute/solo/gain/master into linear multipliers.
 *
 * Solo is additive: if any lane is soloed, non-soloed lanes are silenced.
 */
object StemMix {

    /** Below this, treat the fader as −∞ (hard mute). */
    const val MUTE_THRESHOLD_DB = -96f

    data class Lane(
        val gainDb: Float = 0f,
        val mute: Boolean = false,
        val solo: Boolean = false,
    )

    fun dbToLinear(db: Float): Float {
        if (db.isNaN() || db <= MUTE_THRESHOLD_DB) return 0f
        return 10f.pow(db / 20f)
    }

    fun linearGains(lanes: List<Lane>, masterDb: Float = 0f): FloatArray {
        val anySolo = lanes.any { it.solo }
        val master = dbToLinear(masterDb)
        return FloatArray(lanes.size) { i ->
            val lane = lanes[i]
            if (lane.mute) return@FloatArray 0f
            if (anySolo && !lane.solo) return@FloatArray 0f
            dbToLinear(lane.gainDb) * master
        }
    }

    /**
     * §10 persistence stack, low → high: flat → [profile] → [saved mix] → [session tweaks].
     * Overlay maps win per canonical name. Absent keys are not invented (IGNORE).
     */
    fun compose(
        profile: Map<String, Lane> = emptyMap(),
        saved: Map<String, Lane> = emptyMap(),
        applySaved: Boolean = true,
        tweaks: Map<String, Lane> = emptyMap(),
    ): Map<String, Lane> {
        val base = if (applySaved) profile + saved else profile
        return base + tweaks
    }

    fun composeMaster(
        savedMasterDb: Float = 0f,
        applySaved: Boolean = true,
        sessionMasterDb: Float = 0f,
        sessionMasterSet: Boolean = false,
    ): Float {
        if (sessionMasterSet) return sessionMasterDb
        if (applySaved) return savedMasterDb
        return 0f
    }

    fun isAltered(
        rules: Map<String, Lane>,
        masterDb: Float = 0f,
        profileApplied: Boolean = false,
    ): Boolean {
        if (profileApplied) return true
        if (masterDb != 0f) return true
        return rules.values.any { it.mute || it.solo || it.gainDb != 0f }
    }
}
