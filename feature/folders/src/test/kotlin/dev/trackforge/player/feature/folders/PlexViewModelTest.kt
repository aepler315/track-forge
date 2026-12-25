package dev.trackforge.player.feature.folders

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.plex.PlexClient
import dev.trackforge.player.core.data.plex.PlexException
import dev.trackforge.player.core.data.plex.PlexLibrary
import dev.trackforge.player.core.data.plex.PlexMusicLibrary
import dev.trackforge.player.core.data.plex.PlexPin
import dev.trackforge.player.core.data.plex.PlexServer
import dev.trackforge.player.core.data.plex.PlexSession
import dev.trackforge.player.core.data.plex.PlexSessionStore
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** BN-460: sign-in and picking the Artists, Instrumentals and Stems folders. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlexViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = PlexServer("abc", "PC", "t")
    private val roots = MutableStateFlow<List<Root>>(emptyList())
    private var session: PlexSession? = null
    private val sessions = mockk<PlexSessionStore> { coEvery { get() } answers { session } }
    private val client = mockk<PlexClient>(relaxed = true) {
        coEvery { musicLibraries("abc") } returns listOf(PlexMusicLibrary("3", "Music", listOf("D:\\Music")))
    }
    private val plexLibrary = mockk<PlexLibrary> {
        coEvery { subfolders("abc", "3", "D:\\Music") } returns
            listOf("D:/Music/Artists", "D:/Music/Instrumentals", "D:/Music/Stems", "D:/Music/Podcasts")
    }
    private val library = mockk<LibraryRepository> {
        every { observeRoots() } returns roots
        coEvery { addRoot(any()) } answers {
            val root = firstArg<Root>().let { if (it.id == 0L) it.copy(id = roots.value.size + 1L) else it }
            roots.value = roots.value.filterNot { it.id == root.id } + root
            root.id
        }
    }
    private val scheduler = mockk<ScanScheduler>(relaxed = true)

    @BeforeEach fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterEach fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = PlexViewModel(sessions, client, plexLibrary, library, scheduler, "app.plexmusic")

    @Test
    fun `sign-in opens the approval page, waits, and shows the server's folders`() = runTest(dispatcher) {
        coEvery { client.startSignIn() } returns PlexPin(1, "code", "me", 900)
        var polls = 0
        coEvery { client.completeSignIn(any()) } answers {
            when (++polls) {
                1 -> false
                2 -> throw PlexException(PlexException.Kind.INTERRUPTED, "phone switched networks")
                else -> true.also { session = PlexSession("me", "t", listOf(server)) }
            }
        }
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.state.value.signedIn).isFalse()
        vm.signIn()
        dispatcher.scheduler.advanceTimeBy(1)
        dispatcher.scheduler.runCurrent()
        assertThat(vm.state.value.approveUrl).contains("code=code")
        advanceUntilIdle()
        with(vm.state.value) {
            assertThat(signedIn).isTrue()
            assertThat(approveUrl).isNull()
            assertThat(busy).isNull()
            assertThat(folders.map { it.path }).containsExactly("D:\\Music")
        }
    }

    @Test
    fun `one Music folder expands, is suggested by name, and is saved as three roots`() = runTest(dispatcher) {
        session = PlexSession("me", "t", listOf(server))
        val vm = viewModel()
        advanceUntilIdle()
        vm.expand(vm.state.value.folders.single())
        advanceUntilIdle()
        assertThat(vm.state.value.folders.map { it.type })
            .containsExactly(RootType.MAIN, RootType.INSTRUMENTAL, RootType.STEMS, null).inOrder()
        var saved = false
        vm.save { saved = true }
        advanceUntilIdle()
        assertThat(saved).isTrue()
        assertThat(roots.value.map { it.type }).containsExactly(RootType.MAIN, RootType.INSTRUMENTAL, RootType.STEMS).inOrder()
        assertThat(roots.value.map { it.sortOrder }).containsExactly(0, 1, 2).inOrder()
        verify(exactly = 1) { scheduler.scan(ScanMode.QUICK, ScanTrigger.USER, foreground = true) }
    }

    @Test
    fun `an added folder keeps its row, a new choice changes only the type`() = runTest(dispatcher) {
        session = PlexSession("me", "t", listOf(server))
        val first = viewModel()
        advanceUntilIdle()
        val uri = first.state.value.folders.single().treeUri
        roots.value = listOf(Root(id = 9, type = RootType.MAIN, treeUri = uri, enabled = false))
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.state.value.folders.single().added).isTrue()
        vm.setType(uri, RootType.STEMS)
        vm.save {}
        advanceUntilIdle()
        assertThat(roots.value).containsExactly(Root(id = 9, type = RootType.STEMS, treeUri = uri, enabled = false))
    }

    @Test
    fun `the PC being off explains what to check`() = runTest(dispatcher) {
        session = PlexSession("me", "t", listOf(server))
        coEvery { client.musicLibraries("abc") } throws PlexException(PlexException.Kind.UNREACHABLE, "x")
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.state.value.error).contains("Plex Media Server is running")
        assertThat(vm.state.value.busy).isNull()
    }
}
