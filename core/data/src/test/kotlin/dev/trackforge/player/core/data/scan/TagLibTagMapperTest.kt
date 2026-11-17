package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Native reader output → [ExtractedTags], per container, with keys shaped the way TagLib 2's
 * PropertyMap emits them (§21.3 RG/R128 per-container fixtures, §5 R5-27/R5-28, §15 R15-25).
 */
class TagLibTagMapperTest {

    private fun pairs(vararg kv: Pair<String, String>): Array<String> =
        kv.flatMap { listOf(it.first, it.second) }.toTypedArray()

    @Test
    fun `MP3 ID3v2 - TXXX replaygain, POPM, numbers, technical fields`() {
        val t = TagLibTagMapper.map(
            pairs(
                "TITLE" to "Song",
                "ARTIST" to "A",
                "ARTIST" to "B feat. C",
                "ALBUMARTIST" to "Various Artists",
                "ALBUM" to "Album",
                "TRACKNUMBER" to "3/12",
                "DISCNUMBER" to "1/2",
                "DATE" to "2004-05-03",
                "GENRE" to "Rock",
                "COMMENT" to "nice",
                // ID3v2 TXXX frames surface under their description.
                "REPLAYGAIN_TRACK_GAIN" to "-6.54 dB",
                "REPLAYGAIN_TRACK_PEAK" to "0.988547",
                "REPLAYGAIN_ALBUM_GAIN" to "-7.10 dB",
                "REPLAYGAIN_ALBUM_PEAK" to "1.000000",
                "MUSICBRAINZ_TRACKID" to "rec-1",
                "MUSICBRAINZ_ALBUMID" to "rel-1",
                "TITLESORT" to "Song, The",
                "BPM" to "128",
                "@CODEC" to "MP3",
                "@SAMPLE_RATE" to "44100",
                "@CHANNELS" to "2",
                "@DURATION_MS" to "201000",
                "@BITRATE_KBPS" to "320",
                "@POPM_RATING" to "8",
                "@HAS_PICTURE" to "1",
                "@TAG_TYPES" to "ID3v2,ID3v1",
            ),
        )!!
        assertThat(t.title).isEqualTo("Song")
        assertThat(t.artists).containsExactly("A", "B feat. C").inOrder()
        assertThat(t.artist).isEqualTo("A; B feat. C")
        assertThat(t.albumArtist).isEqualTo("Various Artists")
        assertThat(t.trackNo).isEqualTo(3)
        assertThat(t.trackTotal).isEqualTo(12)
        assertThat(t.discNo).isEqualTo(1)
        assertThat(t.discTotal).isEqualTo(2)
        assertThat(t.releaseDate).isEqualTo("2004-05-03")
        assertThat(t.year).isEqualTo(2004)
        assertThat(t.comment).isEqualTo("nice")
        assertThat(t.replayGain.trackGainDb).isEqualTo(-6.54f)
        assertThat(t.replayGain.trackPeak).isEqualTo(0.988547f)
        assertThat(t.replayGain.albumGainDb).isEqualTo(-7.1f)
        assertThat(t.replayGain.albumPeak).isEqualTo(1f)
        assertThat(t.mbRecordingId).isEqualTo("rec-1")
        assertThat(t.mbReleaseId).isEqualTo("rel-1")
        assertThat(t.titleSort).isEqualTo("Song, The")
        assertThat(t.bpm).isEqualTo(128f)
        assertThat(t.codec).isEqualTo("MP3")
        assertThat(t.sampleRate).isEqualTo(44_100)
        assertThat(t.channels).isEqualTo(2)
        assertThat(t.durationMs).isEqualTo(201_000L)
        assertThat(t.bitrate).isEqualTo(320_000)
        assertThat(t.bitDepth).isNull()
        assertThat(t.rating).isEqualTo(8)
        assertThat(t.hasEmbeddedArt).isTrue()
        assertThat(t.embeddedCue).isNull()
    }

    @Test
    fun `FLAC Vorbis comments - repeated fields, totals, R128 absent, cue block and text`() {
        val t = TagLibTagMapper.map(
            pairs(
                "TITLE" to "Album Image",
                "ARTIST" to "X",
                "ARTIST" to "Y",
                "GENRE" to "Jazz",
                "GENRE" to "Fusion",
                "COMPOSER" to "Z",
                "TRACKNUMBER" to "1",
                "TRACKTOTAL" to "9",
                "DISCNUMBER" to "2",
                "DISCTOTAL" to "3",
                "replaygain_track_gain" to "-3.00 dB",
                "RATING" to "80",
                "CUESHEET" to "TITLE \"Album\"\nTRACK 01 AUDIO\n  TITLE \"One\"\n  INDEX 01 00:00:00\n",
                "@CODEC" to "FLAC",
                "@BITS_PER_SAMPLE" to "24",
                "@SAMPLE_RATE" to "96000",
                "@DURATION_MS" to "3000000",
                "@CUE_BLOCK_TRACK" to "2:61000",
                "@CUE_BLOCK_TRACK" to "1:0",
            ),
        )!!
        assertThat(t.artists).containsExactly("X", "Y").inOrder()
        assertThat(t.genres).containsExactly("Jazz", "Fusion").inOrder()
        assertThat(t.genre).isEqualTo("Jazz; Fusion")
        assertThat(t.composers).containsExactly("Z")
        assertThat(t.trackNo).isEqualTo(1)
        assertThat(t.trackTotal).isEqualTo(9)
        assertThat(t.discNo).isEqualTo(2)
        assertThat(t.discTotal).isEqualTo(3)
        assertThat(t.replayGain.trackGainDb).isEqualTo(-3f)  // key case-insensitive
        assertThat(t.rating).isEqualTo(8)                     // percent scale
        assertThat(t.bitDepth).isEqualTo(24)
        assertThat(t.embeddedCue!!.blockTracks).containsExactly(1 to 0L, 2 to 61_000L).inOrder()
        assertThat(t.embeddedCue!!.text).contains("TRACK 01")
    }

    @Test
    fun `Opus - R128 Q7_8 gains stay on the R128 reference`() {
        val t = TagLibTagMapper.map(
            pairs(
                "TITLE" to "o",
                "R128_TRACK_GAIN" to "-1792",
                "R128_ALBUM_GAIN" to "256",
                "@CODEC" to "Opus",
                "@SAMPLE_RATE" to "48000",
            ),
        )!!
        assertThat(t.replayGain.r128TrackGainDb).isEqualTo(-7f)
        assertThat(t.replayGain.r128AlbumGainDb).isEqualTo(1f)
        assertThat(t.replayGain.trackGainDb).isNull()
        assertThat(t.codec).isEqualTo("Opus")
    }

    @Test
    fun `APEv2 (WavPack) - mixed-case item keys and FMPS rating`() {
        val t = TagLibTagMapper.map(
            pairs(
                "Title" to "w",
                "Replaygain_Album_Gain" to "+1.5 dB",
                "Replaygain_Album_Peak" to "0.5",
                "FMPS_RATING" to "0.5",
                "@CODEC" to "WavPack",
                "@BITS_PER_SAMPLE" to "16",
            ),
        )!!
        assertThat(t.title).isEqualTo("w")
        assertThat(t.replayGain.albumGainDb).isEqualTo(1.5f)
        assertThat(t.replayGain.albumPeak).isEqualTo(0.5f)
        assertThat(t.rating).isEqualTo(5)
    }

    @Test
    fun `MP4 - freeform atoms keep their spelling and are matched case-insensitively`() {
        val t = TagLibTagMapper.map(
            pairs(
                "TITLE" to "m",
                "replaygain_track_gain" to "-8.20 dB",
                "replaygain_track_peak" to "0.91",
                "RATING" to "4",
                "TRACKNUMBER" to "5/10",
                "BPM" to "90",
                "@CODEC" to "ALAC",
                "@BITS_PER_SAMPLE" to "16",
            ),
        )!!
        assertThat(t.replayGain.trackGainDb).isEqualTo(-8.2f)
        assertThat(t.replayGain.trackPeak).isEqualTo(0.91f)
        assertThat(t.rating).isEqualTo(8)  // 4 stars
        assertThat(t.trackNo).isEqualTo(5)
        assertThat(t.trackTotal).isEqualTo(10)
        assertThat(t.codec).isEqualTo("ALAC")
    }

    @Test
    fun `rating precedence and the ignore rule`() {
        // POPM wins over Vorbis-style RATING.
        assertThat(TagLibTagMapper.map(pairs("RATING" to "100", "@POPM_RATING" to "3"))!!.rating).isEqualTo(3)
        // No rating tag at all = unrated.
        assertThat(TagLibTagMapper.map(pairs("TITLE" to "x"))!!.rating).isEqualTo(0)
        // A present but unusable value is ignored (null → stored rating unchanged).
        assertThat(TagLibTagMapper.map(pairs("RATING" to "great"))!!.rating).isNull()
        assertThat(TagLibTagMapper.map(pairs("RATING" to "250"))!!.rating).isNull()
    }

    @Test
    fun `cleanup, NUL-separated lists and blank values`() {
        val t = TagLibTagMapper.map(
            pairs(
                "TITLE" to "  Spaced   Title ",
                "ARTIST" to "A\u0000B",
                "ALBUM" to "   ",
                "GENRE" to "",
                "TRACKNUMBER" to "0",
            ),
        )!!
        assertThat(t.title).isEqualTo("Spaced Title")
        assertThat(t.artists).containsExactly("A", "B").inOrder()
        assertThat(t.album).isNull()
        assertThat(t.genres).isEmpty()
        assertThat(t.genre).isNull()
        assertThat(t.trackNo).isNull()
    }

    @Test
    fun `null, empty or odd input`() {
        assertThat(TagLibTagMapper.map(null)).isNull()
        assertThat(TagLibTagMapper.map(emptyArray())).isNull()
        // A dangling key is dropped; the rest still maps.
        assertThat(TagLibTagMapper.map(arrayOf("TITLE", "t", "ARTIST"))!!.title).isEqualTo("t")
        // Malformed cue block entries are skipped.
        val t = TagLibTagMapper.map(pairs("@CUE_BLOCK_TRACK" to "x:1", "@CUE_BLOCK_TRACK" to "3"))!!
        assertThat(t.embeddedCue).isNull()
    }
}
