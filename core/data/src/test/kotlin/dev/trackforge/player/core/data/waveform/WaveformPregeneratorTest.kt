package dev.trackforge.player.core.data.waveform

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.data.scan.fakeSettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class WaveformPregeneratorTest {

    private fun song(
        id: Long = 1,
        missing: Boolean = false,
        isCueSource: Boolean = false,
        docUri: String = "content://song/$id",
    ) = Song(
        id = id,
        folderId = 1,
        normKey = "artist/album/$id",
        fileName = "s$id.flac",
        docUri = docUri,
        title = "Title",
        artist = "Artist",
        albumArtist = null,
        album = "Album",
        durationMs = 1_000,
        missing = missing,
        isCueSource = isCueSource,
    )

    @Test
    fun `on-demand mode does not decode`() = runTest {
        val repo = mockk<WaveformRepository>(relaxed = true)
        val pregen = DefaultWaveformPregenerator(repo, fakeSettingsRepository())
        pregen.pregenerate(listOf(song()))
        coVerify(exactly = 0) { repo.loadPeaks(any(), any()) }
    }

    @Test
    fun `pregenerate warms playable songs and skips missing or cue-source`() = runTest {
        val repo = mockk<WaveformRepository>(relaxed = true)
        coEvery { repo.loadPeaks(any(), any()) } returns null
        val settings = fakeSettingsRepository(
            extras = mapOf("practice.waveformGeneration" to DefaultWaveformPregenerator.MODE_PREGENERATE),
        )
        val pregen = DefaultWaveformPregenerator(repo, settings)
        val playable = song(id = 1)
        pregen.pregenerate(
            listOf(
                playable,
                song(id = 2, missing = true),
                song(id = 3, isCueSource = true),
                song(id = 4, docUri = ""),
            ),
        )
        coVerify(exactly = 1) { repo.loadPeaks(playable, false) }
    }

    @Test
    fun `pregenerate honors L-R split`() = runTest {
        val repo = mockk<WaveformRepository>(relaxed = true)
        val settings = fakeSettingsRepository(
            extras = mapOf(
                "practice.waveformGeneration" to DefaultWaveformPregenerator.MODE_PREGENERATE,
                "practice.waveformLrSplit" to "true",
            ),
        )
        DefaultWaveformPregenerator(repo, settings).pregenerate(listOf(song()))
        coVerify { repo.loadPeaks(match { it.id == 1L }, true) }
        assertThat(DefaultWaveformPregenerator.MODE_ON_DEMAND).isEqualTo("on_demand")
    }
}
