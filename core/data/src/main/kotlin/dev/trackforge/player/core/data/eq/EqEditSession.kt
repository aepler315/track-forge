package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where band-editor edits are written (§12 [R12-22]). Resolution matches
 * [dev.trackforge.player.core.data.output.PlaybackDspBuilder], so what the editor writes is what
 * plays on the active route.
 */
sealed interface EqEditTarget {
    /** The active profile follows global: edits write the global working set (`eq.bandEditor`). */
    data object Global : EqEditTarget

    /** The active profile binds a user preset: edits write that preset. */
    data class BoundPreset(
        val presetId: String,
        val presetName: String,
        val profile: OutputProfile,
    ) : EqEditTarget

    /**
     * The active profile binds a built-in (read-only) preset. The first real change forks it to a
     * Custom user preset that the profile is re-bound to (§12 [R12-13], BN-076).
     */
    data class BoundBuiltIn(
        val builtInId: String,
        val builtInName: String,
        val profile: OutputProfile,
    ) : EqEditTarget
}

@Singleton
class EqEditSessionFactory @Inject constructor(
    private val store: EqPresetStore,
    private val profiles: OutputProfileStore,
) {
    /** Opens an edit session for the profile that is active on [routeKey]. */
    suspend fun open(routeKey: String): EqEditSession {
        val profile = profiles.resolveActive(routeKey)
        val library = store.getLibrary()
        val (target, bound) = resolveTarget(profile, library)
        val snapshot = bound ?: store.getWorking()
        return EqEditSession(store, profiles, target, snapshot)
    }

    companion object {
        /**
         * Pure R12-22 resolution: the bound preset (looked up by id, then name, like
         * [EqPresetStore.getById]) when it exists, else [EqEditTarget.Global].
         */
        fun resolveTarget(profile: OutputProfile?, library: List<EqPreset>): Pair<EqEditTarget, EqPreset?> {
            val id = profile?.eqPresetId?.takeIf { it.isNotBlank() } ?: return EqEditTarget.Global to null
            val bound = library.firstOrNull { it.id.equals(id, ignoreCase = true) }
                ?: library.firstOrNull { it.name.equals(id, ignoreCase = true) }
                ?: return EqEditTarget.Global to null
            val target = if (bound.builtIn) {
                EqEditTarget.BoundBuiltIn(bound.id, bound.name, profile)
            } else {
                EqEditTarget.BoundPreset(bound.id, bound.name, profile)
            }
            return target to bound
        }

        /** Id of the Custom fork of a built-in for one profile. */
        fun customIdFor(profile: OutputProfile): String =
            "custom-" + profile.deviceKey.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }
}

/**
 * One band-editor session: [snapshot] is the state on entry (the Revert point), [push] writes a
 * draft to the resolved [target] (live preview: `DspSettingsObserver` re-applies DSP on the write),
 * and [revert] restores the entry state, undoing a built-in fork.
 */
class EqEditSession(
    private val store: EqPresetStore,
    private val profiles: OutputProfileStore,
    private val initialTarget: EqEditTarget,
    val snapshot: EqPreset,
) {
    private val lock = Mutex()

    @Volatile
    var target: EqEditTarget = initialTarget
        private set

    private var lastPushed: EqPreset? = null
    private var forkedId: String? = null

    suspend fun push(draft: EqPreset) = lock.withLock { pushLocked(draft) }

    /**
     * Restores [to] (the entry [snapshot] by default, or the last Save point). Going back to the
     * built-in's own sound undoes the fork: the profile is re-bound to the built-in and the Custom
     * preset this session created is removed.
     */
    suspend fun revert(to: EqPreset = snapshot) = lock.withLock {
        val fork = forkedId
        val original = initialTarget
        if (fork != null && original is EqEditTarget.BoundBuiltIn && sameSound(EqLimits.clampPreset(to), snapshot)) {
            rebind(original.profile, original.builtInId)
            store.remove(fork)
            forkedId = null
            target = original
            lastPushed = null
        } else {
            pushLocked(to)
        }
    }

    private suspend fun pushLocked(draft: EqPreset) {
        val clean = EqLimits.clampPreset(draft)
        if (lastPushed?.let { sameSound(it, clean) } == true) return
        when (val t = target) {
            EqEditTarget.Global -> store.saveWorking(
                clean.copy(id = "working", builtIn = false, name = clean.name.ifBlank { snapshot.name }),
            )
            is EqEditTarget.BoundPreset -> store.upsert(
                clean.copy(id = t.presetId, name = t.presetName, builtIn = false),
            )
            is EqEditTarget.BoundBuiltIn -> {
                // Opening the editor or nudging back to the built-in's values never forks.
                if (sameSound(clean, snapshot)) return
                // Never reuse an existing preset's id: another profile may be bound to it, and
                // Revert deletes the fork.
                val taken = store.getLibrary().map { it.id.lowercase() }.toSet()
                val baseId = EqEditSessionFactory.customIdFor(t.profile)
                val id = generateSequence(1) { it + 1 }
                    .map { n -> if (n == 1) baseId else "$baseId-$n" }
                    .first { it.lowercase() !in taken }
                val name = "Custom (${t.profile.displayName})"
                store.upsert(clean.copy(id = id, name = name, builtIn = false))
                rebind(t.profile, id)
                forkedId = id
                target = EqEditTarget.BoundPreset(id, name, t.profile.copy(eqPresetId = id))
            }
        }
        lastPushed = clean
    }

    private suspend fun rebind(profile: OutputProfile, presetId: String) {
        val current = profiles.getProfiles()
            .firstOrNull { it.deviceKey.equals(profile.deviceKey, ignoreCase = true) } ?: profile
        profiles.upsert(current.copy(eqPresetId = presetId))
    }

    companion object {
        /** Same audible result: preamp and band list (names and ids do not matter). */
        fun sameSound(a: EqPreset, b: EqPreset): Boolean =
            a.preampDb == b.preampDb && a.bands == b.bands
    }
}
