package dev.trackforge.player.core.data.privacy

import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.PrivacyFilter
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import javax.inject.Singleton

data class PrivacyState(
    /** In-memory session flag — never persisted; dies on process death (§16 until-app-close). */
    val revealed: Boolean = false,
    /** Persisted [SettingsKeys.PRIVACY_INCOGNITO] toggle (also NP overflow). */
    val manualIncognito: Boolean = false,
    val autoIncognitoWhenRevealed: Boolean = true,
    val autoHideOnScreenOff: Boolean = true,
    val requiresBiometric: Boolean = false,
    val hideInRecents: Boolean = false,
) {
    /** Manual incognito OR auto-incognito while private folders are revealed. */
    val incognito: Boolean
        get() = PrivacyFilter.effectiveIncognito(
            manualIncognito,
            revealed,
            autoIncognitoWhenRevealed,
        )
}

enum class RevealToggleResult { Revealed, Hidden, NeedsBiometric }

/**
 * §16 session: reveal PRIVATE folders until app close (optional biometric gate, auto-hide on
 * screen off). Incognito is the persisted toggle plus auto-incognito-while-revealed.
 */
@Singleton
class PrivacyController @Inject constructor(
    private val settings: SettingsRepository,
    private val library: LibraryRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val suppressionEpoch = AtomicLong(0)
    val suppressionGeneration: Long get() = suppressionEpoch.get()
    private val revealed = MutableStateFlow(false)

    val state: StateFlow<PrivacyState> = combine(
        revealed,
        combine(
            settings.observeValue(SettingsKeys.PRIVACY_INCOGNITO),
            settings.observeValue(SettingsKeys.PRIVACY_AUTO_INCOGNITO_WHEN_REVEALED),
            settings.observeValue(SettingsKeys.PRIVACY_AUTO_HIDE_ON_SCREEN_OFF),
            ::Triple,
        ),
        combine(
            settings.observeValue(SettingsKeys.PRIVACY_REVEAL_METHOD),
            settings.observeValue(SettingsKeys.PRIVACY_HIDE_IN_RECENTS),
            ::Pair,
        ),
    ) { rev, toggles, rest ->
        val (incognitoRaw, autoIncogRaw, autoHideRaw) = toggles
        val (methodRaw, recentsRaw) = rest
        PrivacyState(
            revealed = rev,
            manualIncognito = flag(incognitoRaw, default = false),
            autoIncognitoWhenRevealed = flag(autoIncogRaw, default = true),
            autoHideOnScreenOff = flag(autoHideRaw, default = true),
            requiresBiometric = PrivacyFilter.requiresBiometric(methodRaw),
            hideInRecents = flag(recentsRaw, default = false),
        )
    }.onEach { if (it.incognito) suppressionEpoch.incrementAndGet() }.stateIn(scope, SharingStarted.Eagerly, PrivacyState())

    fun reveal() {
        if (state.value.autoIncognitoWhenRevealed) suppressionEpoch.incrementAndGet()
        revealed.value = true
    }

    fun hide() {
        revealed.value = false
    }

    /**
     * Folders overflow / Settings session toggle. Returns [RevealToggleResult.NeedsBiometric]
     * without changing state so the UI can run [PrivacyAuth] then [reveal].
     */
    fun toggleReveal(): RevealToggleResult {
        if (revealed.value) {
            hide()
            return RevealToggleResult.Hidden
        }
        if (state.value.requiresBiometric) return RevealToggleResult.NeedsBiometric
        reveal()
        return RevealToggleResult.Revealed
    }

    fun onScreenOff() {
        if (state.value.autoHideOnScreenOff) hide()
    }

    fun setManualIncognito(on: Boolean) {
        if (on) suppressionEpoch.incrementAndGet()
        scope.launch { settings.setValue(SettingsKeys.PRIVACY_INCOGNITO, on.toString()) }
    }

    fun observePrivateFolders(): Flow<List<Folder>> =
        library.observeAllFolders().map { PrivacyFilter.markedPrivate(it) }

    private fun flag(raw: String, default: Boolean): Boolean =
        raw.toBooleanStrictOrNull() ?: default
}
