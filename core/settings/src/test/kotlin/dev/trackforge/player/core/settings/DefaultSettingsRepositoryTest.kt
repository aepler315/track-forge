package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.dao.SettingsDao
import dev.trackforge.player.core.model.SettingEntry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class DefaultSettingsRepositoryTest {

    @Test
    fun `unset settings fall back to registry defaults`() = runTest {
        val dao = mockk<SettingsDao> {
            every { observe(any()) } returns MutableStateFlow(null)
        }
        val repository = DefaultSettingsRepository(dao)

        assertThat(repository.instrumentalSuffixes.first()).containsExactly(" (Instrumental)")
        assertThat(repository.stemsSuffixes.first()).containsExactly(" (Stems)")
        assertThat(repository.lenientIgnoreLeadingTrackNumbers.first()).isFalse()
        assertThat(repository.respectNoMedia.first()).isTrue()
        assertThat(repository.ignorePatterns.first()).isEmpty()
        assertThat(repository.minimumDurationFilterEnabled.first()).isFalse()
        assertThat(repository.minimumDurationSeconds.first()).isEqualTo(0)
        assertThat(repository.observeValue("playback.gapless").first()).isEqualTo("true")
    }

    @Test
    fun `a stored list setting round-trips through JSON encoding`() = runTest {
        val stored = MutableStateFlow<SettingEntry?>(null)
        val dao = mockk<SettingsDao> {
            every { observe(any()) } returns MutableStateFlow(null)
            every { observe(SettingsKeys.IGNORE_PATTERNS) } returns stored
            coEvery { upsert(any()) } answers { stored.value = firstArg() }
        }
        val repository = DefaultSettingsRepository(dao)

        repository.setIgnorePatterns(listOf("*.tmp", "Thumbs.db"))

        coVerify { dao.upsert(match { it.settingKey == SettingsKeys.IGNORE_PATTERNS }) }
        assertThat(repository.ignorePatterns.first()).containsExactly("*.tmp", "Thumbs.db").inOrder()
    }

    @Test
    fun `a stored boolean and int setting round-trip`() = runTest {
        val boolStored = MutableStateFlow<SettingEntry?>(null)
        val intStored = MutableStateFlow<SettingEntry?>(null)
        val dao = mockk<SettingsDao> {
            every { observe(any()) } returns MutableStateFlow(null)
            every { observe(SettingsKeys.RESPECT_NOMEDIA) } returns boolStored
            every { observe(SettingsKeys.MINIMUM_DURATION_SECONDS) } returns intStored
            coEvery { upsert(match { it.settingKey == SettingsKeys.RESPECT_NOMEDIA }) } answers {
                boolStored.value = firstArg()
            }
            coEvery { upsert(match { it.settingKey == SettingsKeys.MINIMUM_DURATION_SECONDS }) } answers {
                intStored.value = firstArg()
            }
        }
        val repository = DefaultSettingsRepository(dao)

        repository.setRespectNoMedia(false)
        repository.setMinimumDurationSeconds(30)

        assertThat(repository.respectNoMedia.first()).isFalse()
        assertThat(repository.minimumDurationSeconds.first()).isEqualTo(30)
    }

    @Test
    fun `slider setValue clamps to registry range`() = runTest {
        val stored = MutableStateFlow<SettingEntry?>(null)
        val dao = mockk<SettingsDao> {
            every { observe(any()) } returns MutableStateFlow(null)
            every { observe(SettingsKeys.MINIMUM_DURATION_SECONDS) } returns stored
            coEvery { upsert(any()) } answers { stored.value = firstArg() }
        }
        val repository = DefaultSettingsRepository(dao)

        repository.setValue(SettingsKeys.MINIMUM_DURATION_SECONDS, "999")
        assertThat(repository.observeValue(SettingsKeys.MINIMUM_DURATION_SECONDS).first()).isEqualTo("60")
    }
}
