package dev.trackforge.player.core.data.stats

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.settings.SettingsRepository
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListenRecorderTest {
    private class Fixture(scope: CoroutineScope, privateFolder: Boolean = false) {
        var elapsed = 0L
        val requests = mutableListOf<PlayEventRequest>()
        val stats = mockk<StatsRepository>()
        val values = mutableMapOf<String, MutableStateFlow<String>>()
        val settings = mockk<SettingsRepository> {
            every { observeValue(any()) } answers { values.getOrPut(firstArg()) { MutableStateFlow("") } }
            coEvery { setValue(any(), any()) } answers { values.getOrPut(firstArg()) { MutableStateFlow("") }.value = secondArg() }
        }
        val library = mockk<LibraryRepository> {
            every { observeAllFolders() } returns flowOf(listOf(Folder(id=1, rootId=1, relPath="test", flags=if(privateFolder) FolderFlag.PRIVATE.bit else 0)))
        }
        val privacy = PrivacyController(settings, library, scope)
        val clock = mockk<ListeningClock> { every { nowMs() } answers { elapsed } }
        val recorder = ListenRecorder(stats, privacy, library, scope, clock)
        init { coEvery { stats.recordPlayEvent(any()) } answers { requests += firstArg<PlayEventRequest>() } }
        fun begin(id: Long = 1) { recorder.begin(id,1,600_000,123);recorder.onTransport(true) }
    }
    @Test fun `seek near EOF records elapsed and separate skip position`() = runTest {
        val f=Fixture(backgroundScope);runCurrent();f.begin();f.elapsed=2_000
        f.recorder.finish(ListenEndReason.SKIP,599_000);runCurrent()
        assertThat(f.requests.single().msListened).isEqualTo(2_000)
        assertThat(f.requests.single().skippedAtMs).isEqualTo(599_000)
    }
    @Test fun `resume halfway and natural end do not imply full duration`() = runTest {
        val f=Fixture(backgroundScope);runCurrent();f.begin();f.elapsed=3_000
        f.recorder.finish(ListenEndReason.NATURAL,0);runCurrent()
        assertThat(f.requests.single().msListened).isEqualTo(3_000)
        assertThat(f.requests.single().skippedAtMs).isNull()
    }
    @Test fun `pause buffering and failure intervals are excluded`() = runTest {
        val f=Fixture(backgroundScope);runCurrent();f.begin();f.elapsed=2_000;f.recorder.onTransport(false)
        f.elapsed=200_000;f.recorder.onTransport(true);f.elapsed=201_000
        f.recorder.onTransport(false);f.elapsed=300_000;f.recorder.finish(ListenEndReason.STOP,500_000);runCurrent()
        assertThat(f.requests.single().msListened).isEqualTo(3_000)
    }
    @Test fun `half and double tempo plus repeated loops count wall time`() = runTest {
        val f=Fixture(backgroundScope);runCurrent()
        for (tempo in listOf(0.5f,1f,2f)) {
            f.begin();f.elapsed+=10_000
            f.recorder.finish(ListenEndReason.STOP,500,tempoAtPlay=tempo);runCurrent()
        }
        assertThat(f.requests.map { it.msListened }).containsExactly(10_000L,10_000L,10_000L)
        assertThat(f.requests.map { it.tempoAtPlay }).containsExactly(0.5f,1f,2f)
    }
    @Test fun `same song variants preserve attribution and finish is idempotent`() = runTest {
        val f=Fixture(backgroundScope);runCurrent();f.begin();f.elapsed=1_000;f.recorder.begin(1,1,600_000,999)
        f.elapsed=2_000;f.recorder.finish(ListenEndReason.NATURAL,0);f.recorder.finish(ListenEndReason.SKIP,99);runCurrent()
        assertThat(f.requests.single().startedAt).isEqualTo(123)
        assertThat(f.requests.single().msListened).isEqualTo(2_000)
    }
    @Test fun `track transition starts a fresh elapsed interval`() = runTest {
        val f=Fixture(backgroundScope);runCurrent();f.begin();f.elapsed=1_000;f.recorder.finish(ListenEndReason.NATURAL,0)
        f.begin(2);f.elapsed=4_000;f.recorder.finish(ListenEndReason.STOP,800);runCurrent()
        assertThat(f.requests.map { it.msListened }).containsExactly(1_000L,3_000L).inOrder()
    }
    @Test fun `production incognito on off between transport ticks permanently suppresses listen`() = runTest {
        val f=Fixture(backgroundScope);runCurrent();f.begin();f.elapsed=1_000
        f.privacy.setManualIncognito(true);f.privacy.setManualIncognito(false);runCurrent()
        f.elapsed=2_000;f.recorder.finish(ListenEndReason.STOP,2000);runCurrent()
        assertThat(f.requests).isEmpty()
        f.begin(2);f.elapsed=3_000;f.recorder.finish(ListenEndReason.STOP,1000);runCurrent()
        assertThat(f.requests.single().songId).isEqualTo(2)
    }
    @Test fun `incognito at begin remains suppressed after it is disabled`() = runTest {
        val f=Fixture(backgroundScope);f.privacy.setManualIncognito(true);runCurrent();f.begin()
        f.privacy.setManualIncognito(false);runCurrent();f.elapsed=1_000;f.recorder.finish(ListenEndReason.STOP,1000);runCurrent()
        assertThat(f.requests).isEmpty()
    }
    @Test fun `unrevealed private and zero elapsed listens write nothing`() = runTest {
        val f=Fixture(backgroundScope,true);runCurrent();f.begin();f.elapsed=1_000;f.recorder.finish(ListenEndReason.STOP,1000);runCurrent()
        assertThat(f.requests).isEmpty()
        val public=Fixture(backgroundScope);runCurrent();public.begin();public.recorder.finish(ListenEndReason.SKIP,500_000);runCurrent()
        assertThat(public.requests).isEmpty()
    }
}
