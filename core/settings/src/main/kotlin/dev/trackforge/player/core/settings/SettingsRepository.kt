package dev.trackforge.player.core.settings

import kotlinx.coroutines.flow.Flow

/**
 * Typed + generic access to the settings store. Defaults and allowed ranges come from
 * [SettingsRegistry]; values are string-encoded in Room (§4/§19).
 */
interface SettingsRepository {
    /** Raw stored string (or registry default when unset). */
    fun observeValue(key: String): Flow<String>

    suspend fun setValue(key: String, value: String)

    /**
     * R19.10-02: erases stored values of removed keys listed in
     * [SettingsRegistry.purgeOnUpgrade] (the `meta.geniusKey` secret) so they do not linger on
     * disk. Run once per launch; writes only when such a key still holds a value.
     */
    suspend fun purgeRemovedKeys() {}

    /**
     * R4-15 / R15-05 one-time migration source: plaintext values that M1 builds stored in the
     * settings table under `secret` keys (`meta.discogsToken`, `meta.musixmatchKey`, …). The
     * SecretStore (core:data) moves each one into Keystore-encrypted storage and then calls
     * [eraseLegacySecret]. Empty once migrated.
     */
    suspend fun legacySecretValues(): Map<String, String> = emptyMap()

    /** Erases a migrated secret's plaintext row from the settings table (BN-453). */
    suspend fun eraseLegacySecret(key: String) {}

    // --- Convenience typed accessors for live consumers -------------------------

    val instrumentalSuffixes: Flow<List<String>>
    val stemsSuffixes: Flow<List<String>>
    val lenientIgnoreLeadingTrackNumbers: Flow<Boolean>
    val respectNoMedia: Flow<Boolean>
    val ignorePatterns: Flow<List<String>>
    val minimumDurationFilterEnabled: Flow<Boolean>
    val minimumDurationSeconds: Flow<Int>
    val preferCueSplit: Flow<Boolean>
    val hideCueSource: Flow<Boolean>
    val statsCountThresholdPercent: Flow<Int>
    val statsCountThresholdMinutes: Flow<Int>

    suspend fun setInstrumentalSuffixes(value: List<String>)
    suspend fun setStemsSuffixes(value: List<String>)
    suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean)
    suspend fun setRespectNoMedia(value: Boolean)
    suspend fun setIgnorePatterns(value: List<String>)
    suspend fun setMinimumDurationFilterEnabled(value: Boolean)
    suspend fun setMinimumDurationSeconds(value: Int)
    suspend fun setPreferCueSplit(value: Boolean)
    suspend fun setHideCueSource(value: Boolean)
    suspend fun setStatsCountThresholdPercent(value: Int)
    suspend fun setStatsCountThresholdMinutes(value: Int)
}
