package dev.trackforge.player.core.data.output

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class PlaybackDspBuilderTest {

    private fun song(gainDb: Float?, peak: Float?) = Song(
        folderId = 1,
        normKey = "a",
        fileName = "a.flac",
        docUri = "content://a",
        title = "A",
        artist = null,
        albumArtist = null,
        album = null,
        rgTrackGain = gainDb,
        rgTrackPeak = peak,
    )

    private suspend fun builder(): PlaybackDspBuilder {
        val settings = FakeSettings()
        settings.setValue("audio.replayGainMode", "track")
        return PlaybackDspBuilder(settings, EqPresetStore(settings), ReverbPresetStore(settings))
    }

    @Test
    fun `unknown peak is passed to the engine as 0 so boosts are not capped`() = runTest {
        val config = builder().build(song(gainDb = 6f, peak = null), profile = null)
        assertThat(config.rgGainDb).isEqualTo(6f)
        assertThat(config.rgPeak).isEqualTo(0f)
    }

    @Test
    fun `known peak is forwarded for clip protection`() = runTest {
        val config = builder().build(song(gainDb = 8f, peak = 0.9f), profile = null)
        assertThat(config.rgPeak).isEqualTo(0.9f)
    }

    @Test
    fun `no song means no replaygain and unknown peak`() = runTest {
        val config = builder().build(song = null, profile = null)
        assertThat(config.rgGainDb).isEqualTo(0f)
        assertThat(config.rgPeak).isEqualTo(0f)
    }

    private class FakeSettings : SettingsRepository {
        private val flows = mutableMapOf<String, MutableStateFlow<String>>()

        override fun observeValue(key: String): Flow<String> =
            flows.getOrPut(key) { MutableStateFlow("") }

        override suspend fun setValue(key: String, value: String) {
            flows.getOrPut(key) { MutableStateFlow(value) }.value = value
        }

        override val instrumentalSuffixes: Flow<List<String>> = flowOf(emptyList())
        override val stemsSuffixes: Flow<List<String>> = flowOf(emptyList())
        override val lenientIgnoreLeadingTrackNumbers: Flow<Boolean> = flowOf(false)
        override val respectNoMedia: Flow<Boolean> = flowOf(true)
        override val ignorePatterns: Flow<List<String>> = flowOf(emptyList())
        override val minimumDurationFilterEnabled: Flow<Boolean> = flowOf(false)
        override val minimumDurationSeconds: Flow<Int> = flowOf(0)
        override val preferCueSplit: Flow<Boolean> = flowOf(true)
        override val hideCueSource: Flow<Boolean> = flowOf(true)
        override val statsCountThresholdPercent: Flow<Int> = flowOf(50)
        override val statsCountThresholdMinutes: Flow<Int> = flowOf(4)
        override suspend fun setInstrumentalSuffixes(value: List<String>) = Unit
        override suspend fun setStemsSuffixes(value: List<String>) = Unit
        override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) = Unit
        override suspend fun setRespectNoMedia(value: Boolean) = Unit
        override suspend fun setIgnorePatterns(value: List<String>) = Unit
        override suspend fun setMinimumDurationFilterEnabled(value: Boolean) = Unit
        override suspend fun setMinimumDurationSeconds(value: Int) = Unit
        override suspend fun setPreferCueSplit(value: Boolean) = Unit
        override suspend fun setHideCueSource(value: Boolean) = Unit
        override suspend fun setStatsCountThresholdPercent(value: Int) = Unit
        override suspend fun setStatsCountThresholdMinutes(value: Int) = Unit
    }
}
