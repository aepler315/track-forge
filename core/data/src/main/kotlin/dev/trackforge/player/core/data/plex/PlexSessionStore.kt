package dev.trackforge.player.core.data.plex

import dev.trackforge.player.core.data.secrets.SecretStore
import dev.trackforge.player.core.settings.SettingsKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** The Plex sign-in, kept as one Keystore-encrypted value in the [SecretStore] ([R4-15]). */
@Singleton
class PlexSessionStore @Inject constructor(private val secrets: SecretStore) {
    private val lock = Mutex()
    private var cached: PlexSession? = null

    val signedIn: Flow<Boolean> = secrets.observePresent(SettingsKeys.PLEX_SESSION)

    suspend fun get(): PlexSession? = lock.withLock {
        cached ?: secrets.get(SettingsKeys.PLEX_SESSION)
            ?.let { runCatching { PlexJson.decodeFromString(PlexSession.serializer(), it) }.getOrNull() }
            ?.also { cached = it }
    }

    suspend fun server(id: String): PlexServer? = get()?.servers?.firstOrNull { it.id == id }

    suspend fun put(session: PlexSession) = lock.withLock {
        secrets.put(SettingsKeys.PLEX_SESSION, PlexJson.encodeToString(PlexSession.serializer(), session))
        cached = session
    }

    suspend fun clear() = lock.withLock {
        cached = null
        secrets.remove(SettingsKeys.PLEX_SESSION)
    }
}
