package dev.trackforge.player.core.data.tags

import dev.trackforge.player.core.common.MusicBrainzRecordingParser
import dev.trackforge.player.core.common.TagCandidate
import dev.trackforge.player.core.common.TagFields
import dev.trackforge.player.core.data.net.OnlineClient
import dev.trackforge.player.core.data.net.OnlineProvider
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §15 MusicBrainz recording search. Keyless. Fetch is user-initiated (the editor's Fetch
 * button, R15-06). Requests go through the shared [OnlineClient] (R15-09): its MusicBrainz lane
 * is serial and ≤1 req/s app-wide, honours Retry-After, and sends the R15-02 User-Agent.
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
        val encoded = URLEncoder.encode(q, Charsets.UTF_8.name())
        val json = online.get(
            OnlineProvider.MUSICBRAINZ,
            "https://musicbrainz.org/ws/2/recording/?query=$encoded&fmt=json&limit=5",
        ).bodyOrNull ?: return emptyList()
        return MusicBrainzRecordingParser.parse(json)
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
}
