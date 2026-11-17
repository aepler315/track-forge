package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where reverb-editor edits are written (§12 [R12-22], BN-164). Resolution matches
 * [dev.trackforge.player.core.data.output.PlaybackDspBuilder] (bound preset by id, then name;
 * otherwise the global working params), so what the editor writes is what plays on the active route.
 */
sealed interface ReverbEditTarget {
    /** The active profile follows global: edits write the working params (`reverb.params`). */
    data object Global : ReverbEditTarget

    /** The active profile binds a user preset: edits write that preset. */
    data class BoundPreset(
        val presetId: String,
        val presetName: String,
        val profile: OutputProfile,
    ) : ReverbEditTarget

    /**
     * The active profile binds a built-in (read-only) preset. The first audible change forks it to a
     * Custom user preset the profile is re-bound to (§12 [R12-13], as for EQ in BN-083).
     */
    data class BoundBuiltIn(
        val builtInId: String,
        val builtInName: String,
        val profile: OutputProfile,
    ) : ReverbEditTarget
}

@Singleton
class ReverbEditSessionFactory @Inject constructor(
    private val store: ReverbPresetStore,
    private val profiles: OutputProfileStore,
) {
    /** Opens an edit session for the profile that is active on [routeKey]. */
    suspend fun open(routeKey: String): ReverbEditSession {
        val profile = profiles.resolveActive(routeKey)
        val (target, bound) = resolveTarget(profile, store.getLibrary())
        val snapshot = bound ?: store.getWorking()
        return ReverbEditSession(store, profiles, target, snapshot)
    }

    companion object {
        /** Pure R12-22 resolution, the same lookup as [ReverbPresetStore.getById]. */
        fun resolveTarget(
            profile: OutputProfile?,
            library: List<ReverbPreset>,
        ): Pair<ReverbEditTarget, ReverbPreset?> {
            val id = profile?.reverbPresetId?.takeIf { it.isNotBlank() } ?: return ReverbEditTarget.Global to null
            val bound = library.firstOrNull { it.id.equals(id, ignoreCase = true) }
                ?: library.firstOrNull { it.name.equals(id, ignoreCase = true) }
                ?: return ReverbEditTarget.Global to null
            val target = if (bound.builtIn) {
                ReverbEditTarget.BoundBuiltIn(bound.id, bound.name, profile)
            } else {
                ReverbEditTarget.BoundPreset(bound.id, bound.name, profile)
            }
            return target to bound
        }

        /** Id of the Custom reverb fork of a built-in for one profile. */
        fun customIdFor(profile: OutputProfile): String =
            "custom-reverb-" + profile.deviceKey.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }
}

/**
 * One reverb-editor session: [snapshot] is the state on entry (the Revert point), [push] writes a
 * draft to the resolved [target] (live preview: `DspSettingsObserver` re-applies DSP on the write of
 * `reverb.params`, `reverb.library` or the profile list), and [revert] restores the entry state,
 * undoing a built-in fork.
 */
class ReverbEditSession(
    private val store: ReverbPresetStore,
    private val profiles: OutputProfileStore,
    private val initialTarget: ReverbEditTarget,
    val snapshot: ReverbPreset,
) {
    private val lock = Mutex()

    @Volatile
    var target: ReverbEditTarget = initialTarget
        private set

    private var lastPushed: ReverbPreset? = null
    private var forkedId: String? = null

    suspend fun push(draft: ReverbPreset) = lock.withLock { pushLocked(draft) }

    /** Restores [to] (the entry [snapshot] by default); back to a built-in's sound undoes the fork. */
    suspend fun revert(to: ReverbPreset = snapshot) = lock.withLock {
        val fork = forkedId
        val original = initialTarget
        if (fork != null && original is ReverbEditTarget.BoundBuiltIn && sameSound(clamp(to), snapshot)) {
            rebind(original.profile, original.builtInId)
            store.remove(fork)
            forkedId = null
            target = original
            lastPushed = null
        } else {
            pushLocked(to)
        }
    }

    private suspend fun pushLocked(draft: ReverbPreset) {
        val clean = clamp(draft)
        if (lastPushed?.let { sameSound(it, clean) } == true) return
        when (val t = target) {
            ReverbEditTarget.Global -> store.saveWorking(
                clean.copy(id = "working", builtIn = false, name = clean.name.ifBlank { snapshot.name }),
            )
            is ReverbEditTarget.BoundPreset -> store.upsert(
                clean.copy(id = t.presetId, name = t.presetName, builtIn = false),
            )
            is ReverbEditTarget.BoundBuiltIn -> {
                if (sameSound(clean, snapshot)) return
                // Never reuse an existing preset's id: another profile may be bound to it, and
                // Revert deletes the fork.
                val taken = store.getLibrary().map { it.id.lowercase() }.toSet()
                val baseId = ReverbEditSessionFactory.customIdFor(t.profile)
                val id = generateSequence(1) { it + 1 }
                    .map { n -> if (n == 1) baseId else "$baseId-$n" }
                    .first { it.lowercase() !in taken }
                val name = "Custom (${t.profile.displayName})"
                store.upsert(clean.copy(id = id, name = name, builtIn = false))
                rebind(t.profile, id)
                forkedId = id
                target = ReverbEditTarget.BoundPreset(id, name, t.profile.copy(reverbPresetId = id))
            }
        }
        lastPushed = clean
    }

    private suspend fun rebind(profile: OutputProfile, presetId: String) {
        val current = profiles.getProfiles()
            .firstOrNull { it.deviceKey.equals(profile.deviceKey, ignoreCase = true) } ?: profile
        profiles.upsert(current.copy(reverbPresetId = presetId))
    }

    companion object {
        /** The ranges `PlaybackDspBuilder` applies (§12 / §19.5); stored values match what plays. */
        fun clamp(p: ReverbPreset): ReverbPreset = p.copy(
            decaySec = p.decaySec.coerceIn(0.1f, 10f),
            preDelayMs = p.preDelayMs.coerceIn(0f, 200f),
            damping = p.damping.coerceIn(0f, 1f),
            // §12 R12-07 physical units, as PlaybackDspBuilder plays them: a legacy draft without
            // dampingHz is migrated from its 0–1 damping (R4.1-08), so the stored cutoff is explicit.
            size = p.size.coerceIn(ReverbPreset.MIN_SIZE, ReverbPreset.MAX_SIZE),
            dampingHz = p.effectiveDampingHz.coerceIn(ReverbPreset.MIN_DAMPING_HZ, ReverbPreset.MAX_DAMPING_HZ),
            diffusion = p.diffusion.coerceIn(0f, 0.95f),
            wet = p.wet.coerceIn(0f, 1f),
            dry = p.dry.coerceIn(0f, 1f),
            wetLowCutHz = p.wetLowCutHz.coerceIn(20f, 1000f),
        )

        /**
         * Same audible result: every parameter, ignoring id, name and the built-in flag. The HF cutoff
         * is compared as played ([ReverbPreset.effectiveDampingHz]); the legacy 0–1 damping only
         * matters through it, so a legacy preset and its migrated copy sound the same.
         */
        fun sameSound(a: ReverbPreset, b: ReverbPreset): Boolean = audible(a) == audible(b)

        private fun audible(p: ReverbPreset) =
            p.copy(id = "", name = "", builtIn = false, damping = 0f, dampingHz = p.effectiveDampingHz)
    }
}
