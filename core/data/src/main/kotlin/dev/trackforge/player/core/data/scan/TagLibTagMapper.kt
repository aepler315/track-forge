package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.ReplayGainTags
import dev.trackforge.player.core.common.TagValueParsing
import dev.trackforge.player.engine.audio.NativeTagReader.TagKeys

/**
 * Maps the native reader's flat key/value pairs (TagLib PropertyMap with upper-cased keys plus
 * `@` synthetic keys, see [dev.trackforge.player.engine.audio.NativeTagReader]) to
 * [ExtractedTags]. Pure, so every container's key shape is covered by JVM tests.
 *
 * Key map (TagLib unified PropertyMap names, Picard conventions — §5 R5-27/R5-32, §15 R15-10):
 * TITLE, ARTIST, ALBUMARTIST, ALBUM, TRACKNUMBER (`n/N`) + TRACKTOTAL/TOTALTRACKS, DISCNUMBER +
 * DISCTOTAL/TOTALDISCS, DATE, GENRE, COMPOSER, COMMENT (TagLib takes the description-less COMM),
 * LYRICS, *SORT, BPM, MUSICBRAINZ_TRACKID (recording), MUSICBRAINZ_RELEASETRACKID (track),
 * MUSICBRAINZ_ALBUMID (release), MUSICBRAINZ_RELEASEGROUPID, MUSICBRAINZ_ARTISTID,
 * DISCOGS_RELEASE_ID, REPLAYGAIN_*, R128_*, RATING / FMPS_RATING, CUESHEET.
 */
object TagLibTagMapper {

    fun map(pairs: Array<String>?): ExtractedTags? {
        if (pairs == null || pairs.size < 2) return null
        val tags = LinkedHashMap<String, MutableList<String>>()
        var i = 0
        while (i + 1 < pairs.size) {
            tags.getOrPut(TagValueParsing.key(pairs[i])) { mutableListOf() } += pairs[i + 1]
            i += 2
        }
        fun all(vararg keys: String): List<String> = keys.flatMap { tags[it].orEmpty() }
        fun first(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
            tags[key]?.firstNotNullOfOrNull(TagValueParsing::clean)
        }
        fun firstInt(key: String): Int? = first(key)?.toIntOrNull()

        val artists = TagValueParsing.values(all("ARTIST"))
        val albumArtists = TagValueParsing.values(all("ALBUMARTIST"))
        val genres = TagValueParsing.values(all("GENRE"))
        val composers = TagValueParsing.values(all("COMPOSER"))
        val (trackNo, trackTotalInline) = TagValueParsing.numberPair(first("TRACKNUMBER"))
        val (discNo, discTotalInline) = TagValueParsing.numberPair(first("DISCNUMBER"))
        val date = first("DATE", "YEAR")

        return ExtractedTags(
            title = first("TITLE"),
            artist = TagValueParsing.join(artists),
            albumArtist = TagValueParsing.join(albumArtists),
            album = first("ALBUM"),
            trackNo = trackNo,
            trackTotal = trackTotalInline ?: TagValueParsing.positiveInt(first("TRACKTOTAL", "TOTALTRACKS")),
            discNo = discNo,
            year = TagValueParsing.yearOf(date),
            genre = TagValueParsing.join(genres),
            composer = TagValueParsing.join(composers),
            comment = first("COMMENT"),
            durationMs = first(TagKeys.DURATION_MS)?.toLongOrNull() ?: 0L,
            codec = first(TagKeys.CODEC),
            sampleRate = firstInt(TagKeys.SAMPLE_RATE),
            // Same unit as the MMR path (bits per second).
            bitrate = firstInt(TagKeys.BITRATE_KBPS)?.let { it * 1000 },
            channels = firstInt(TagKeys.CHANNELS),
            hasEmbeddedArt = first(TagKeys.HAS_PICTURE) == "1",
            lyrics = tags["LYRICS"]?.firstOrNull { it.isNotBlank() }?.trim(),
            artists = artists,
            albumArtists = albumArtists,
            genres = genres,
            composers = composers,
            discTotal = discTotalInline ?: TagValueParsing.positiveInt(first("DISCTOTAL", "TOTALDISCS")),
            releaseDate = date,
            bitDepth = firstInt(TagKeys.BITS_PER_SAMPLE)?.takeIf { it > 0 },
            replayGain = ReplayGainTags.fromTags { first(it) },
            rating = rating(tags) { first(it) },
            titleSort = first("TITLESORT"),
            artistSort = first("ARTISTSORT"),
            albumArtistSort = first("ALBUMARTISTSORT"),
            albumSort = first("ALBUMSORT"),
            bpm = TagValueParsing.bpm(first("BPM")),
            mbRecordingId = first("MUSICBRAINZ_TRACKID"),
            mbTrackId = first("MUSICBRAINZ_RELEASETRACKID"),
            mbReleaseId = first("MUSICBRAINZ_ALBUMID"),
            mbReleaseGroupId = first("MUSICBRAINZ_RELEASEGROUPID"),
            mbArtistId = first("MUSICBRAINZ_ARTISTID"),
            discogsReleaseId = first("DISCOGS_RELEASE_ID", "DISCOGS_RELEASEID"),
            embeddedCue = embeddedCue(tags),
        )
    }

    /**
     * §15 R15-25: POPM (already selected and mapped natively), then Vorbis/MP4 RATING, then
     * FMPS_RATING. No rating tag at all → 0 (unrated); a present but unusable value → null.
     */
    private fun rating(tags: Map<String, List<String>>, first: (String) -> String?): Int? {
        tags[TagKeys.POPM_RATING]?.firstOrNull()?.toIntOrNull()?.let { return it.coerceIn(0, 10) }
        val raw = first("RATING") ?: first("FMPS_RATING") ?: return 0
        return TagValueParsing.ratingFromScaledValue(raw)
    }

    private fun embeddedCue(tags: Map<String, List<String>>): EmbeddedCue? {
        val block = tags[TagKeys.CUE_BLOCK_TRACK].orEmpty().mapNotNull { entry ->
            val number = entry.substringBefore(':').toIntOrNull()
            val start = entry.substringAfter(':', missingDelimiterValue = "").toLongOrNull()
            if (number != null && start != null && number > 0 && start >= 0) number to start else null
        }.sortedBy { it.second }
        val text = tags["CUESHEET"]?.firstOrNull { it.isNotBlank() }
        val cue = EmbeddedCue(blockTracks = block, text = text)
        return cue.takeUnless { it.isEmpty }
    }
}
