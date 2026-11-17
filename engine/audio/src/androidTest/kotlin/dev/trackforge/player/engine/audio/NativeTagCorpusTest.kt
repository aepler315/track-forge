package dev.trackforge.player.engine.audio

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import java.io.File

/**
 * D1 (2026-11-17) on-device tag corpus: real encoder output (ffmpeg + metaflac + mutagen, see
 * assets/tag-corpus/README.md) read through TagLib's FileRef over the fd stream on the device's
 * libtag.so. Covers each M1 container's format resolution (the dynamic_casts in tag_logic),
 * the PropertyMap key shapes the scanner maps, POPM selection and the FLAC CUESHEET block.
 */
class NativeTagCorpusTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val copies = mutableListOf<File>()

    @After fun cleanup() { copies.forEach { it.delete() } }

    private fun read(asset: String, displayName: String = asset): Map<String, List<String>> {
        val file = File(context.cacheDir, "corpus-$displayName")
        InstrumentationRegistry.getInstrumentation().context.assets
            .open("tag-corpus/$asset").use { input -> file.outputStream().use { input.copyTo(it) } }
        copies += file
        val pairs = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
            NativeTagReader.read(it.fd, displayName)
        }
        assertThat(pairs).isNotNull()
        Log.i("NativeTagCorpusTest", "$asset -> ${pairs!!.toList().chunked(2).joinToString { "${it[0]}=${it[1]}" }}")
        return pairs.toList().chunked(2).groupBy({ it[0] }, { it[1] })
    }

    @Test
    fun mp3Id3v24TxxxReplayGainAndPopmSelection() {
        val tags = read("corpus.mp3")
        assertThat(tags["TITLE"]).containsExactly("Corpus MP3")
        assertThat(tags["ARTIST"]).containsExactly("MP3 Artist")
        assertThat(tags["REPLAYGAIN_TRACK_GAIN"]).containsExactly("-3.20 dB")
        assertThat(tags["REPLAYGAIN_TRACK_PEAK"]).containsExactly("0.700000")
        // R15-25: the TrackForge POPM (196 → 4 stars) wins over the WMP one (64 → 2 stars).
        assertThat(tags[NativeTagReader.TagKeys.POPM_RATING]).containsExactly("8")
        assertThat(tags[NativeTagReader.TagKeys.CODEC]).containsExactly("MP3")
        assertThat(tags[NativeTagReader.TagKeys.SAMPLE_RATE]).containsExactly("44100")
        assertThat(tags[NativeTagReader.TagKeys.CHANNELS]).containsExactly("1")
    }

    @Test
    fun opusR128Gains() {
        val tags = read("corpus.opus")
        assertThat(tags["TITLE"]).containsExactly("Corpus Opus")
        assertThat(tags["R128_TRACK_GAIN"]).containsExactly("-1280")
        assertThat(tags["R128_ALBUM_GAIN"]).containsExactly("-1024")
        assertThat(tags[NativeTagReader.TagKeys.SAMPLE_RATE]).containsExactly("48000")
    }

    @Test
    fun alacM4aFreeformReplayGain() {
        val tags = read("corpus.m4a")
        assertThat(tags["TITLE"]).containsExactly("Corpus ALAC")
        assertThat(tags["ARTIST"]).containsExactly("ALAC Artist")
        assertThat(tags["REPLAYGAIN_TRACK_GAIN"]).containsExactly("-4.00 dB")
        assertThat(tags[NativeTagReader.TagKeys.SAMPLE_RATE]).containsExactly("44100")
        assertThat(tags[NativeTagReader.TagKeys.BITS_PER_SAMPLE]).containsExactly("16")
    }

    @Test
    fun wav24BitInfoTags() {
        val tags = read("corpus.wav")
        assertThat(tags["TITLE"]).containsExactly("Corpus WAV")
        assertThat(tags[NativeTagReader.TagKeys.SAMPLE_RATE]).containsExactly("48000")
        assertThat(tags[NativeTagReader.TagKeys.BITS_PER_SAMPLE]).containsExactly("24")
    }

    @Test
    fun metaflacCueSheetBlockUsesIndex01() {
        val tags = read("corpus-cue.flac")
        assertThat(tags["TITLE"]).containsExactly("Corpus FLAC")
        assertThat(tags[NativeTagReader.TagKeys.CUE_BLOCK_TRACK]).containsExactly("1:0", "2:1000", "3:2000").inOrder()
    }

    @Test
    fun extensionlessDisplayNameStillSniffsTheContainer() {
        // SAF can hand out names without an extension; FileRef must fall back to content sniffing.
        val tags = read("corpus.mp3", displayName = "corpus-noext")
        assertThat(tags["TITLE"]).containsExactly("Corpus MP3")
    }
}
