package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.common.StemMix
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

/**
 * §10 stem mixer state owner: active profile + saved mix + live session tweaks/master.
 *
 * Owns composition ([StemMix.compose]) and the published [StemMixSnapshot]. The
 * controller decides *when* gains are recomputed (it owns [AudioEngine] and the
 * prepared stem lanes) and passes both into [pushGains]; everything mixer-shaped
 * lives here.
 */
class StemMixCoordinator(
    private val libraryRepository: LibraryRepository,
    private val settings: SettingsRepository,
) {
    private val _mix = MutableStateFlow(StemMixSnapshot())
    val mixState: StateFlow<StemMixSnapshot> = _mix.asStateFlow()

    private var profileRules: Map<String, StemMixRule> = emptyMap()
    private var savedRules: Map<String, StemMixRule> = emptyMap()
    private var savedMasterDb: Float = 0f
    private var sessionTweaks: Map<String, StemMixRule> = emptyMap()
    private var sessionMasterDb: Float = 0f
    private var sessionMasterSet: Boolean = false
    private var cachedProfiles: List<StemProfile> = emptyList()
    private var activeProfileId: Long? = null
    private var enterStemsState: String = "saved_else_flat"

    /** Live mixer tweak (§10 session layer). Applied on the next [pushGains]. */
    fun updateTweak(stemName: String, rule: StemMixRule) {
        sessionTweaks = sessionTweaks + (stemName to rule)
    }

    fun setSessionMasterDb(masterDb: Float) {
        sessionMasterDb = masterDb
        sessionMasterSet = true
    }

    /** Reset tweaks to identity for the active lanes and zero the session master. */
    fun resetMix(activeStems: List<Stem>) {
        sessionTweaks = activeStems.associate { stem ->
            (stem.canonicalName ?: stem.rawName) to StemMixRule()
        }
        sessionMasterDb = 0f
        sessionMasterSet = true
    }

    fun resetSessionTweaks() {
        sessionTweaks = emptyMap()
        sessionMasterSet = false
        sessionMasterDb = 0f
    }

    /**
     * Settings/profile collector callback: cache the combined snapshot and refresh
     * the profile rules. Mix layers reload separately (see [loadLayers]).
     */
    fun onProfileSettingsChanged(id: Long?, enter: String, profiles: List<StemProfile>) {
        cachedProfiles = profiles
        activeProfileId = id
        enterStemsState = enter.ifBlank { "saved_else_flat" }
        val profile = activeProfileId?.let { active -> cachedProfiles.firstOrNull { it.id == active } }
        profileRules = profile?.decodedRules() ?: emptyMap()
    }

    /** Drop all session/saved/profile state — song change or full teardown. */
    fun clearSession() {
        sessionTweaks = emptyMap()
        sessionMasterDb = 0f
        sessionMasterSet = false
        savedRules = emptyMap()
        savedMasterDb = 0f
        profileRules = emptyMap()
        publish()
    }

    /**
     * Load the saved mix + profile layer set for [songId] (§10 session layer).
     * [keepTweaks] preserves live tweaks across a settings-driven reload.
     */
    suspend fun loadLayers(songId: Long, keepTweaks: Boolean) {
        if (!keepTweaks) {
            sessionTweaks = emptyMap()
            sessionMasterSet = false
            sessionMasterDb = 0f
        }
        cachedProfiles = libraryRepository.observeStemProfiles().first()
        activeProfileId = settings.observeValue(SettingsKeys.ACTIVE_STEM_PROFILE_ID).first().toLongOrNull()
        enterStemsState = settings.observeValue(SettingsKeys.ENTER_STEMS_STATE).first()
            .ifBlank { "saved_else_flat" }
        val applySaved = enterStemsState != "always_flat"
        val saved = if (applySaved) libraryRepository.savedMixForSong(songId) else null
        savedRules = saved?.let { parseMixJson(it.mix) } ?: emptyMap()
        savedMasterDb = saved?.masterDb ?: 0f
        val profile = activeProfileId?.let { active -> cachedProfiles.firstOrNull { it.id == active } }
        profileRules = profile?.decodedRules() ?: emptyMap()
    }

    /**
     * Compose §10 gains from profile + saved + tweaks, publish the resolved
     * snapshot, and push linear gains to the prepared engine lanes.
     */
    fun pushGains(engine: AudioEngine, activeStems: List<Stem>) {
        val applySaved = enterStemsState != "always_flat"
        val resolved = StemMix.compose(
            profile = profileRules.toLanes(),
            saved = savedRules.toLanes(),
            applySaved = applySaved,
            tweaks = sessionTweaks.toLanes(),
        )
        val master = StemMix.composeMaster(
            savedMasterDb = savedMasterDb,
            applySaved = applySaved,
            sessionMasterDb = sessionMasterDb,
            sessionMasterSet = sessionMasterSet,
        )
        publish(resolved, master)
        if (activeStems.isEmpty()) return
        val lanes = activeStems.map { stem ->
            val name = stem.canonicalName ?: stem.rawName
            resolved[name] ?: StemMix.Lane()
        }
        engine.setStemGains(StemMix.linearGains(lanes, master))
    }

    private fun publish(
        resolved: Map<String, StemMix.Lane> = emptyMap(),
        master: Float = 0f,
    ) {
        val profileApplied = activeProfileId != null && profileRules.isNotEmpty()
        _mix.value = StemMixSnapshot(
            rules = resolved.mapValues { (_, lane) ->
                StemMixRule(gainDb = lane.gainDb, mute = lane.mute, solo = lane.solo)
            },
            masterDb = master,
            activeProfileId = activeProfileId,
            profiles = cachedProfiles,
            altered = StemMix.isAltered(resolved, master, profileApplied),
        )
    }

    private fun parseMixJson(raw: String): Map<String, StemMixRule> = try {
        Json.decodeFromString(raw)
    } catch (_: Exception) {
        emptyMap()
    }

    private fun Map<String, StemMixRule>.toLanes(): Map<String, StemMix.Lane> =
        mapValues { (_, rule) -> StemMix.Lane(gainDb = rule.gainDb, mute = rule.mute, solo = rule.solo) }
}

/** Resolved stem mixer (§10): profile + saved mix + session tweaks. */
data class StemMixSnapshot(
    val rules: Map<String, StemMixRule> = emptyMap(),
    val masterDb: Float = 0f,
    val activeProfileId: Long? = null,
    val profiles: List<StemProfile> = emptyList(),
    val altered: Boolean = false,
)