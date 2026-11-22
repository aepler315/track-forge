package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.MusicBrainzRecordingParser
import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.data.net.OnlineClient
import dev.trackforge.player.core.data.net.OnlineProvider
import dev.trackforge.player.core.data.net.OnlineRequest
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §15 / §31 MusicBrainz recording search. Keyless. The shared [OnlineClient] supplies the
 * compliant User-Agent [R15-02] and the app-wide ≤1 req/s serial limiter with Retry-After
 * handling [R15-09]. Fetch is user-initiated (the editor's Fetch button).
 */
@Singleton
class MusicBrainzLookup @Inject constructor(
    private val settings: SettingsRepository,
    private val online: OnlineClient,
) : MetadataLookup {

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

    private suspend fun get(query: String): String? =
        online.getText(OnlineRequest(OnlineProvider.MUSICBRAINZ, requestUrl(query), mapOf("Accept" to "application/json")))

    private fun buildQuery(fields: TagFields): String = buildString {
        fields.title?.takeIf { it.isNotBlank() }?.let { append("recording:\"${quoted(it)}\"") }
        fields.artist?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" AND ")
            append("artist:\"${quoted(it)}\"")
        }
        fields.album?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" AND ")
            append("release:\"${quoted(it)}\"")
        }
    }

    companion object {
        /** Escapes `\` and `"` so a tag value cannot close its Lucene phrase early. */
        internal fun quoted(value: String): String = value.trim().replace("\\", "\\\\").replace("\"", "\\\"")

        internal fun requestUrl(query: String): String {
            val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
            return "https://musicbrainz.org/ws/2/recording/?query=$encoded&fmt=json&limit=5"
        }
    }
}
