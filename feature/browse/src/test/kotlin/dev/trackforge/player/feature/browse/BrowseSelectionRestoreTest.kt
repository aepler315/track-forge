package dev.trackforge.player.feature.browse

import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.browse.AlbumKey
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * §18.0a [R18.0a-04]: the Albums and Artists list-detail selection lives in SavedStateHandle, so a
 * recreated ViewModel (process death, or a new ViewModel after the saved state is restored) shows
 * the same detail. Back clears it in order (§18.0b [R18.0b-04]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseSelectionRestoreTest {

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun albums(handle: SavedStateHandle) =
        AlbumsViewModel(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), handle)

    private fun artists(handle: SavedStateHandle) =
        ArtistsViewModel(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), handle)

    /** What the platform does across process death: only the saved keys and values survive. */
    private fun restored(handle: SavedStateHandle) =
        SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })

    @Test
    fun `an open album survives recreation and Back closes it`() {
        val handle = SavedStateHandle()
        val key = AlbumKey(folderId = 42L, title = "Kind of Blue")
        albums(handle).open(key)

        val recreated = albums(restored(handle))
        assertThat(recreated.selectedAlbumKey).isEqualTo(key)

        recreated.close()
        assertThat(recreated.selectedAlbumKey).isNull()
    }

    @Test
    fun `artist page and an album opened from it survive recreation, Back walks album then artist`() {
        val handle = SavedStateHandle()
        val first = artists(handle)
        first.openArtist("Miles Davis")
        first.openAlbum(AlbumKey(7L, "Sketches of Spain"))

        val recreated = artists(restored(handle))
        assertThat(recreated.selectedArtistName).isEqualTo("Miles Davis")
        assertThat(recreated.selectedAlbumKey).isEqualTo(AlbumKey(7L, "Sketches of Spain"))

        recreated.back()
        assertThat(recreated.selectedAlbumKey).isNull()
        assertThat(recreated.selectedArtistName).isEqualTo("Miles Davis")
        recreated.back()
        assertThat(recreated.selectedArtistName).isNull()
    }

    @Test
    fun `opening another artist clears the album opened from the previous one`() {
        val vm = artists(SavedStateHandle())
        vm.openArtist("A")
        vm.openAlbum(AlbumKey(1L, "X"))
        vm.openArtist("B")
        assertThat(vm.selectedAlbumKey).isNull()
    }

    @Test
    fun `album keys round-trip, including titles with separators and an empty title`() {
        listOf(AlbumKey(1L, "A/B: C"), AlbumKey(0L, ""), AlbumKey(Long.MAX_VALUE, "x\u0000y")).forEach { key ->
            assertThat(SavedAlbumKey.decode(SavedAlbumKey.encode(key))).isEqualTo(key)
        }
        assertThat(SavedAlbumKey.decode(null)).isNull()
        assertThat(SavedAlbumKey.decode("garbage")).isNull()
    }
}
