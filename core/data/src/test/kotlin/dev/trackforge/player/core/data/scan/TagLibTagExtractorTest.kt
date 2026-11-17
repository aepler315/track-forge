package dev.trackforge.player.core.data.scan

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/** Per-file MMR fallback: only a file neither reader can read is a decode failure. */
class TagLibTagExtractorTest {

    private class RecordingFallback(private val result: ExtractedTags?) : TagExtractor {
        val calls = mutableListOf<String>()
        override suspend fun extract(docUri: String): ExtractedTags? {
            calls += docUri
            return result
        }
    }

    private val mmrTags = tags(title = "from mmr")

    @Test
    fun `native result wins and the fallback is not consulted`() = runBlocking<Unit> {
        val fallback = RecordingFallback(mmrTags)
        val extractor = TagLibTagExtractor(
            NativeTagSource { arrayOf("TITLE", "from taglib", "@DURATION_MS", "1000") },
            fallback,
        )
        val tags = extractor.extract("doc://a.flac")!!
        assertThat(tags.title).isEqualTo("from taglib")
        assertThat(tags.durationMs).isEqualTo(1000L)
        assertThat(fallback.calls).isEmpty()
    }

    @Test
    fun `native unavailable or unparseable falls back per file`() = runBlocking<Unit> {
        val fallback = RecordingFallback(mmrTags)
        val extractor = TagLibTagExtractor(NativeTagSource { null }, fallback)
        assertThat(extractor.extract("doc://b.mp3")!!.title).isEqualTo("from mmr")
        assertThat(fallback.calls).containsExactly("doc://b.mp3")
    }

    @Test
    fun `a native exception falls back instead of aborting the scan`() = runBlocking<Unit> {
        val fallback = RecordingFallback(mmrTags)
        val extractor = TagLibTagExtractor(NativeTagSource { error("boom") }, fallback)
        assertThat(extractor.extract("doc://c.ogg")!!.title).isEqualTo("from mmr")
    }

    @Test
    fun `native tags without a length take duration and missing tech fields from the fallback`() = runBlocking<Unit> {
        val probe = mmrTags.copy(durationMs = 245_000L, codec = "audio/mpeg", bitrate = 320_000, sampleRate = 44_100)
        val fallback = RecordingFallback(probe)
        val extractor = TagLibTagExtractor(
            NativeTagSource { arrayOf("TITLE", "from taglib", "@CODEC", "MP3") },
            fallback,
        )
        val tags = extractor.extract("doc://e.mp3")!!
        assertThat(tags.title).isEqualTo("from taglib")
        assertThat(tags.durationMs).isEqualTo(245_000L)
        assertThat(tags.codec).isEqualTo("MP3")  // native value kept
        assertThat(tags.bitrate).isEqualTo(320_000)
        assertThat(tags.sampleRate).isEqualTo(44_100)
        assertThat(fallback.calls).containsExactly("doc://e.mp3")
    }

    @Test
    fun `native tags without a length stay native when the fallback cannot read the file`() = runBlocking<Unit> {
        val extractor = TagLibTagExtractor(
            NativeTagSource { arrayOf("TITLE", "from taglib") },
            RecordingFallback(null),
        )
        val tags = extractor.extract("doc://f.mp3")!!
        assertThat(tags.title).isEqualTo("from taglib")
        assertThat(tags.durationMs).isEqualTo(0L)
    }

    @Test
    fun `both readers failing is a decode failure`() = runBlocking<Unit> {
        val extractor = TagLibTagExtractor(NativeTagSource { null }, RecordingFallback(null))
        assertThat(extractor.extract("doc://d.wv")).isNull()
    }
}
