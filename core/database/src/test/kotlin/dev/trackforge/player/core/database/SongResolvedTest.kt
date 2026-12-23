package dev.trackforge.player.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.EffectiveFlags
import dev.trackforge.player.core.model.EffectiveFlags.Node
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.TagMaskField
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** v13 derived reads: `songs_resolved` (§5 [R5-42], [R5-43]) and `folders.effectiveFlags` (§4 [R4-03]). */
@RunWith(RobolectricTestRunner::class)
class SongResolvedTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private val tagged = Song(
        folderId = 1, normKey = "k", fileName = "f", docUri = "d", title = "T", artist = "A", albumArtist = "AA", album = "L",
        trackNo = 3, discNo = 2, year = 1999, genre = "G", composer = "C", comment = "N",
        pathTitle = "pT", pathArtist = "pA", pathAlbum = "pL", pathTrackNo = 9,
    )

    private suspend fun resolve(song: Song): List<Any?> {
        val id = db.songDao().upsert(song)
        return db.searchIndexDao().resolved(listOf(id)).single().run {
            listOf(title, artist, albumArtist, album, trackNo, discNo, year, genre, composer, comment)
        }
    }

    @Test
    fun `each mask bit switches exactly its own field`() = runBlocking {
        val raw = listOf("T", "A", "AA", "L", 3, 2, 1999, "G", "C", "N")
        assertThat(resolve(tagged)).isEqualTo(raw)
        // The view's columns, in the order of the enum, with what each reads when masked.
        val masked = listOf("pT", "pA", "pA", "pL", 9, null, null, null, null, null)
        assertThat(TagMaskField.entries).hasSize(masked.size)
        TagMaskField.entries.forEachIndexed { i, field ->
            val expected = raw.toMutableList<Any?>().also { it[i] = masked[i] }
            assertThat(resolve(tagged.copy(tagMaskEffective = field.bit))).isEqualTo(expected)
        }
    }

    @Test
    fun `an empty tag falls back to the path value without a mask`() = runBlocking {
        val untagged = tagged.copy(title = null, artist = " ", albumArtist = "", album = null, trackNo = null)
        assertThat(resolve(untagged).take(5)).containsExactly("pT", "pA", "pA", "pL", 9).inOrder()
    }

    @Test
    fun `effective flags inherit only recursive bits and survive a parent cycle`() {
        val flags = EffectiveFlags.resolveAll(
            listOf(Node(1, null, 0b11, 0b10), Node(2, 1, 0b100, 0), Node(3, 2, 0, 0), Node(4, 5, 0, 0), Node(5, 4, 1, 1)),
        )
        assertThat(flags).containsExactly(1L, 0b11, 2L, 0b110, 3L, 0b10, 4L, 1, 5L, 1)
    }

    @Test
    fun `editing a folder's rules re-materialises its subtree`() = runBlocking {
        val dao = db.folderDao()
        val private = FolderFlag.PRIVATE.bit
        val parent = dao.upsert(Folder(rootId = 1, relPath = "A"))
        val child = dao.upsert(Folder(rootId = 1, relPath = "A/B", parentId = parent))

        dao.updateRules(dao.getById(parent)!!.copy(flags = private, flagsRecursive = private))
        assertThat(dao.getById(child)!!.effectiveFlags).isEqualTo(private)
        dao.updateRules(dao.getById(parent)!!.copy(flagsRecursive = 0))
        assertThat(dao.getById(parent)!!.effectiveFlags).isEqualTo(private)
        assertThat(dao.getById(child)!!.effectiveFlags).isEqualTo(0)
    }
}
