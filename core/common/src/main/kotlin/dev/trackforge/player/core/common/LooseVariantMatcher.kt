package dev.trackforge.player.core.common

/**
 * Second-chance variant matching (BN-463), for instrumental files and stem folders whose §6 normKey
 * equals no main song's. It works on normKeys and forgives only what exports usually change:
 * - another way to say "instrumental" or "stems" (`[Instrumental]`, `- Instrumental`, `(Inst)`);
 * - a track number on one side only, or in another style (`04 Song`, `1-04 Song`, `4. Song`);
 * - `_` for a space or for a character Windows does not allow;
 * - an album folder on one side only (`Artist/Song` against `Artist/Album/Song`).
 *
 * A match counts only when exactly one song fits; otherwise the file stays an orphan.
 */
class LooseVariantMatcher(mains: List<Pair<String, Long>>) {
    private class Entry(val depth: Int, val id: Long)

    private val byPath = HashMap<String, MutableList<Entry>>()
    private val byArtistAndTitle = HashMap<String, MutableList<Entry>>()

    init {
        for ((normKey, id) in mains) {
            val segments = segments(normKey)
            val entry = Entry(segments.size, id)
            byPath.getOrPut(segments.joinToString("/")) { mutableListOf() } += entry
            artistAndTitle(segments)?.let { byArtistAndTitle.getOrPut(it) { mutableListOf() } += entry }
        }
    }

    /** The one song [variantNormKey] can mean, or null. */
    fun match(variantNormKey: String): Long? {
        val segments = segments(variantNormKey)
        byPath[segments.joinToString("/")]?.let { return it.singleOrNull()?.id }
        // Only when the folder depth differs: with an album on both sides, a different album is a
        // different recording.
        return artistAndTitle(segments)?.let { byArtistAndTitle[it] }
            ?.filter { it.depth != segments.size }
            ?.singleOrNull()?.id
    }

    companion object {
        private val MARKER = Regex(
            """\s*(?:[(\[{]\s*(?:instrumentals?|inst\.?|stems?)(?:\s+(?:version|mix))?\s*[)\]}]""" +
                """|\s-\s*(?:instrumentals?|inst|stems?)(?:\s+version)?|\s(?:instrumental|stems))$""",
        )
        private val TRACK_NUMBER = Regex("""^(?:\d{1,2}-)?\d{1,3}(?:\s*[.\-]\s*|\s+)(?=\S)""")
        private val SPACES = Regex("""[\s_]+""")

        /** The comparable form of a song or file name, also for searching a list of orphans. */
        fun title(name: String): String = marker(name).replace(TRACK_NUMBER, "")

        private fun marker(segment: String): String {
            val clean = segment.lowercase().replace(SPACES, " ").trim()
            return clean.replace(MARKER, "").ifBlank { clean }
        }

        private fun segments(normKey: String): List<String> {
            val raw = normKey.split('/')
            return raw.mapIndexed { i, segment -> if (i == raw.lastIndex) title(segment) else marker(segment) }
        }

        private fun artistAndTitle(segments: List<String>): String? =
            if (segments.size < 2) null else "${segments.first()}/${segments.last()}"
    }
}
