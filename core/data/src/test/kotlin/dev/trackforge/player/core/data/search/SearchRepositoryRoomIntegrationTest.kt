package dev.trackforge.player.core.data.search

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * §7/§21.3 `the-black.regression` (MUST ship in CI): library seeded with "The Black", its
 * instrumental variant, and 15 items containing "black" in assorted fields. Query "The Black"
 * returns the song first, the instrumental never, and no tier-3+ item above any tier-1/2 item.
 */
@RunWith(RobolectricTestRunner::class)
class SearchRepositoryRoomIntegrationTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: SearchRepository
    private var folderId = 0L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DefaultSearchRepository(db.searchDao(), db.songDao(), db.folderDao())
        folderId = runBlocking { db.folderDao().upsert(Folder(rootId = 1, relPath = "")) }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertSong(
        title: String?,
        fileName: String = "${title ?: "untitled"}.flac",
        artist: String? = "Neutral Artist",
        album: String? = null,
        genre: String? = null,
        composer: String? = null,
        comment: String? = null,
        inFolder: Long = folderId,
    ): Long = db.songDao().upsert(
        Song(
            folderId = inFolder,
            normKey = fileName.lowercase(),
            fileName = fileName,
            docUri = "doc://$fileName",
            title = title,
            artist = artist,
            albumArtist = null,
            album = album,
            genre = genre,
            composer = composer,
            comment = comment,
        ),
    )

    @Test
    fun `the-black regression - exact title first, variant never, strict tier order`() = runBlocking {
        val theBlackId = insertSong("The Black", artist = "Avenged Sevenfold")
        db.variantDao().upsert(
            Variant(songId = theBlackId, type = VariantType.INSTRUMENTAL, docUri = "doc://The Black (Instrumental).flac"),
        )

        // 15 items containing "black" in assorted fields.
        insertSong("The Blackout") // tier 2
        insertSong("The Black Parade") // tier 2
        insertSong("Back in Black") // partial (tier 9)
        insertSong("Paint It Black") // partial
        insertSong("Blackbird") // partial
        insertSong("Black Hole Sun") // partial
        insertSong("Blackened") // partial
        insertSong("Men in Black") // partial
        insertSong("Fade to Black") // partial
        insertSong("War Pigs", artist = "Black Sabbath") // partial (artist has "black", not "the black")
        insertSong("Lonely Boy", artist = "The Black Keys") // tier 4 (artist prefix)
        insertSong("Enter Sandman", album = "The Black Album") // tier 5 (album prefix)
        insertSong("Frostbite", genre = "the black metal") // tier 7 (genre whole-word contains)
        insertSong("Untagged Demo", comment = "the black one, remaster later") // tier 7
        insertSong(null, fileName = "the black bootleg.flac") // tier 8 (filename)

        val results = repository.searchSongs("The Black")

        // The song titled "The Black" is first — the canonical ranking-discipline case (§1 pillar 4).
        assertThat(results.first().title).isEqualTo("The Black")

        // The instrumental variant never appears: no result carries its docUri.
        assertThat(results.map { it.docUri }).doesNotContain("doc://The Black (Instrumental).flac")

        // All 16 seeded songs are retrieved (nothing containing "black" vanishes).
        assertThat(results).hasSize(16)

        // No tier-3+ item ranks above any tier-1/2 item: positions 0..2 are exactly the
        // exact-match and the two starts-with titles.
        assertThat(results.take(3).map { it.title })
            .containsExactly("The Black", "The Black Parade", "The Blackout")
            .inOrder()

        // Spot-check deeper tier order: artist-prefix (4) above album-prefix (5), both above
        // tag matches (7), filename (8), and partial token matches (9).
        val titles = results.map { it.title ?: it.fileName }
        fun rank(t: String) = titles.indexOf(t).also { assertThat(it).isAtLeast(0) }
        assertThat(rank("Lonely Boy")).isLessThan(rank("Enter Sandman"))
        assertThat(rank("Enter Sandman")).isLessThan(rank("Frostbite"))
        assertThat(rank("Frostbite")).isLessThan(rank("the black bootleg.flac"))
        assertThat(rank("the black bootleg.flac")).isLessThan(rank("Back in Black"))
    }

    @Test
    fun `EXCL_SEARCH folders are filtered at query time, recursively`() = runBlocking<Unit> {
        val excludedFolder = db.folderDao().upsert(
            Folder(
                rootId = 1,
                relPath = "Hidden",
                flags = FolderFlag.EXCL_SEARCH.bit,
                flagsRecursive = FolderFlag.EXCL_SEARCH.bit,
            ),
        )
        val childOfExcluded = db.folderDao().upsert(
            Folder(rootId = 1, relPath = "Hidden/Deeper", parentId = excludedFolder),
        )
        insertSong("The Black Widow", inFolder = excludedFolder)
        insertSong("The Black Dahlia", inFolder = childOfExcluded)
        insertSong("The Black", inFolder = folderId)

        val results = repository.searchSongs("The Black")

        assertThat(results.map { it.title }).containsExactly("The Black")
    }

    @Test
    fun `unrevealed PRIVATE folders are filtered at query time`() = runBlocking<Unit> {
        val privateFolder = db.folderDao().upsert(
            Folder(rootId = 1, relPath = "Vault", flags = FolderFlag.PRIVATE.bit),
        )
        insertSong("The Black Book", inFolder = privateFolder)
        insertSong("The Black", inFolder = folderId)

        assertThat(repository.searchSongs("The Black").map { it.title }).containsExactly("The Black")
        assertThat(repository.searchSongs("The Black", privateRevealed = true).map { it.title })
            .containsExactly("The Black", "The Black Book")
    }

    @Test
    fun `fuzzy fallback matches a typo the FTS prefix index misses when strict results are sparse`() = runBlocking<Unit> {
        // A substituted letter (d -> f) breaks every remaining prefix match in "wonderwall",
        // so the strict FTS pass returns nothing at all; the fallback should still find it.
        insertSong("Wonderwall", artist = "Oasis")
        insertSong("Champagne Supernova", artist = "Oasis")

        val results = repository.searchSongs("Wonferwall")

        assertThat(results.map { it.title }).containsExactly("Wonderwall")
    }

    @Test
    fun `fuzzy fallback requires every query token to be close, not just one`() = runBlocking {
        insertSong("Wonderwall", artist = "Oasis")

        // "wonferwall" is edit-distance 1 from "wonderwall", but "zzz" is close to nothing —
        // the fallback is an AND across tokens, not a partial-match relaxation.
        val results = repository.searchSongs("Wonferwall zzz")

        assertThat(results).isEmpty()
    }

    @Test
    fun `fuzzy fallback rejects short tokens that only fuzzy-resemble a word`() = runBlocking {
        insertSong("The Black")

        // "teh" is a classic transposition typo of "the", but tokens under 5 characters require
        // an exact or prefix word match instead of edit distance — too short to be meaningful.
        val results = repository.searchSongs("teh")

        assertThat(results).isEmpty()
    }
}
