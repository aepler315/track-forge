package dev.trackforge.player.core.data.stats

import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.VariantMode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListenRecorderTest {

    private fun recorder(
        stats: StatsRepository = mockk(relaxed = true),
        privacy: PrivacyController = mockk(relaxed = true),
        library: LibraryRepository = mockk(relaxed = true),
        scope: kotlinx.coroutines.CoroutineScope,
        folders: List<Folder> = emptyList(),
        privacyState: PrivacyState = PrivacyState(),
    ): Pair<ListenRecorder, StatsRepository> {
        every { privacy.state } returns MutableStateFlow(privacyState)
        every { library.observeAllFolders() } returns flowOf(folders)
        coEvery { stats.recordPlayEvent(any()) } returns Unit
        return ListenRecorder(stats, privacy, library, scope) to stats
    }

    @Test
    fun `skip logs position and does not mark skippedAtMs on stop`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 1, folderId = 1, durationMs = 10_000, startedAt = 1_000)
        recorder.finish(ListenEndReason.SKIP, positionMs = 3_000)
        runCurrent()
        coVerify {
            stats.recordPlayEvent(
                match {
                    it.songId == 1L &&
                        it.startedAt == 1_000L &&
                        it.msListened == 3_000L &&
                        it.skippedAtMs == 3_000L &&
                        it.sessionId != null
                },
            )
        }

        recorder.begin(songId = 2, folderId = 1, durationMs = 10_000, startedAt = 2_000)
        recorder.finish(ListenEndReason.STOP, positionMs = 4_000)
        runCurrent()
        coVerify {
            stats.recordPlayEvent(
                match {
                    it.songId == 2L && it.msListened == 4_000L && it.skippedAtMs == null
                },
            )
        }
    }

    @Test
    fun `natural end uses duration even if engine position has already moved`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 1, folderId = 1, durationMs = 10_000, startedAt = 1_000)
        recorder.finish(ListenEndReason.NATURAL, positionMs = 0)
        runCurrent()
        coVerify {
            stats.recordPlayEvent(
                match {
                    it.songId == 1L && it.msListened == 10_000L && it.skippedAtMs == null
                },
            )
        }
    }

    @Test
    fun `zero-ms skip writes nothing`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 1, folderId = 1, durationMs = 10_000, startedAt = 1_000)
        recorder.finish(ListenEndReason.SKIP, positionMs = 0)
        runCurrent()
        coVerify(exactly = 0) { stats.recordPlayEvent(any()) }
    }

    @Test
    fun `second finish is a no-op so natural-then-skipToNext stays NATURAL`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 1, folderId = 1, durationMs = 8_000, startedAt = 1_000)
        recorder.finish(ListenEndReason.NATURAL, positionMs = 8_000)
        recorder.finish(ListenEndReason.SKIP, positionMs = 8_000)
        runCurrent()
        coVerify(exactly = 1) {
            stats.recordPlayEvent(match { it.skippedAtMs == null && it.msListened == 8_000L })
        }
    }

    @Test
    fun `begin of the same song does not restart the listen`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 1, folderId = 1, durationMs = 10_000, startedAt = 1_000)
        recorder.begin(songId = 1, folderId = 1, durationMs = 10_000, startedAt = 9_999)
        recorder.finish(ListenEndReason.STOP, positionMs = 2_000)
        runCurrent()
        coVerify {
            stats.recordPlayEvent(match { it.startedAt == 1_000L })
        }
    }

    @Test
    fun `incognito and unrevealed PRIVATE write nothing`() = runTest {
        val privateFolder = Folder(id = 7, rootId = 1, relPath = "Secret", flags = FolderFlag.PRIVATE.bit)

        val (incognito, incognitoStats) = recorder(
            scope = this,
            privacyState = PrivacyState(manualIncognito = true),
        )
        incognito.begin(songId = 1, folderId = 1, durationMs = 10_000, startedAt = 1_000)
        incognito.finish(ListenEndReason.NATURAL, positionMs = 10_000)
        runCurrent()
        coVerify(exactly = 0) { incognitoStats.recordPlayEvent(any()) }

        val (hidden, hiddenStats) = recorder(
            scope = this,
            folders = listOf(privateFolder),
            privacyState = PrivacyState(revealed = false),
        )
        hidden.begin(songId = 2, folderId = 7, durationMs = 10_000, startedAt = 2_000)
        hidden.finish(ListenEndReason.NATURAL, positionMs = 10_000)
        runCurrent()
        coVerify(exactly = 0) { hiddenStats.recordPlayEvent(any()) }
    }

    @Test
    fun `metadata at finish is forwarded onto the request`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 3, folderId = 1, durationMs = 5_000, startedAt = 50)
        recorder.finish(
            reason = ListenEndReason.SKIP,
            positionMs = 1_500,
            variantMode = VariantMode.STEMS,
            stemsAltered = true,
            tempoAtPlay = 0.8f,
            pitchAtPlay = -2f,
            outputDeviceKey = "bt:aabb",
            contextType = "playlist",
            contextId = "9",
        )
        runCurrent()
        coVerify {
            stats.recordPlayEvent(
                match { req ->
                    req.variantMode == VariantMode.STEMS &&
                        req.stemsAltered &&
                        req.tempoAtPlay == 0.8f &&
                        req.pitchAtPlay == -2f &&
                        req.outputDeviceKey == "bt:aabb" &&
                        req.contextType == "playlist" &&
                        req.contextId == "9"
                },
            )
        }
    }

    @Test
    fun `skip position is clamped to duration`() = runTest {
        val (recorder, stats) = recorder(scope = this)
        recorder.begin(songId = 1, folderId = 1, durationMs = 5_000, startedAt = 1)
        recorder.finish(ListenEndReason.SKIP, positionMs = 99_000)
        runCurrent()
        coVerify {
            stats.recordPlayEvent(match { it.msListened == 5_000L && it.skippedAtMs == 5_000L })
        }
    }
}
