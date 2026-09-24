package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.MusicBrainzRecordingParser
import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §15 / §31 MusicBrainz recording search. Keyless; compliant UA; ≤1 req/s.
 * Fetch is user-initiated (the editor's Fetch button).
 */
@Singleton
class MusicBrainzLookup @Inject constructor(
    private val settings: SettingsRepository,
) : MetadataLookup {

    private val mutex = Mutex()
    private var lastRequestAt = 0L

    override suspend fun search(query: TagFields): List<TagCandidate> {
        val enabled = settings.observeValue(SettingsKeys.MUSICBRAINZ_ENABLED).first()
            .ifBlank { "true" }
            .toBooleanStrictOrNull() ?: true
        if (!enabled) return emptyList()
        val q = buildQuery(query)
        if (q.isBlank()) return emptyList()
        val json = get(q) ?: return emptyList()
        return MusicBrainzRecordingParser.parse(json)
    }

    private suspend fun get(query: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val wait = 1_000L - (System.currentTimeMillis() - lastRequestAt)
            if (wait > 0) delay(wait)
            lastRequestAt = System.currentTimeMillis()
        }
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val url = URL("https://musicbrainz.org/ws/2/recording/?query=$encoded&fmt=json&limit=5")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        return@withContext try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            Timber.w(t, "MusicBrainz search failed")
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun buildQuery(fields: TagFields): String = buildString {
        fields.title?.takeIf { it.isNotBlank() }?.let { append("recording:\"$it\"") }
        fields.artist?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" AND ")
            append("artist:\"$it\"")
        }
        fields.album?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" AND ")
            append("release:\"$it\"")
        }
    }

    companion object {
        // §31: App/Version (contact). No extra settings invented.
        const val USER_AGENT = "TrackForge/0.1.0 (trackforge@local)"
    }
}
