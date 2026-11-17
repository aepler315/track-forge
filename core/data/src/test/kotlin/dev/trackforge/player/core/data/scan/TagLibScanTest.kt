package dev.trackforge.player.core.data.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.ReplayGainTags
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.RatingSource
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.TagValueField
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Scanner over TagLib-shaped tags: multi-values into `song_tag_values` (§5 R5-28), RG/R128,
 * bit depth and tag ratings into `songs` (§8.8, §15 R15-25), and embedded cue children with
 * sidecar/embedded precedence (§5 R5-34, §19.1) that survive QUICK rescans.
 */
@RunWith(RobolectricTestRunner::class)
class TagLibScanTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun addMainRoot() = db.rootDao().upsert(Root(type = RootType.MAIN, treeUri = "tree://main"))

    private fun richTags(rating: Int? = 6) = tags(title = "Song", durationMs = 200_000).copy(
        artist = "A; B",
        artists = listOf("A", "B"),
        genre = "Jazz; Fusion",
        genres = listOf("Jazz", "Fusion"),
        composer = "C",
        composers = listOf("C"),
        bitDepth = 24,
        replayGain = ReplayGainTags.Values(
            trackGainDb = -6.5f,
            trackPeak = 0.9f,
            albumGainDb = -7f,
            albumPeak = 0.95f,
            r128TrackGainDb = -2f,
            r128AlbumGainDb = -3f,
        ),
        rating = rating,
        bpm = 126.5f,
    )

    @Test
    fun `multi-values go to song_tag_values with joined display strings, plus RG, bit depth and rating`() = runBlocking<Unit> {
        addMainRoot()
        val tree = FakeFileTreeSource(mapOf("tree://main" to listOf(file("doc://Song.flac", "Song.flac"))))

        db.scanner(tree, tagExtractor = CountingTagExtractor(default = richTags())).scanAll()

        val song = db.songDao().findByIdentity(1, "Song.flac", 0)!!
        assertThat(song.artist).isEqualTo("A; B")
        assertThat(song.genre).isEqualTo("Jazz; Fusion")
        assertThat(song.bitDepth).isEqualTo(24)
        assertThat(song.rgTrackGain).isEqualTo(-6.5f)
        assertThat(song.rgTrackPeak).isEqualTo(0.9f)
        assertThat(song.rgAlbumGain).isEqualTo(-7f)
        assertThat(song.rgAlbumPeak).isEqualTo(0.95f)
        assertThat(song.r128TrackGain).isEqualTo(-2f)  // stored on the R128 reference
        assertThat(song.r128AlbumGain).isEqualTo(-3f)
        assertThat(song.rating).isEqualTo(6)
        assertThat(song.ratingSource).isEqualTo(RatingSource.TAG)
        // §11 R11-28 (BN-261): the BPM tag is kept as songs.tagBpm.
        assertThat(song.tagBpm).isEqualTo(126.5f)

        val values = db.songTagValueDao().getForSong(song.id)
        assertThat(values.filter { it.field == TagValueField.ARTIST }.sortedBy { it.ordinal }.map { it.value })
            .containsExactly("A", "B").inOrder()
        assertThat(values.filter { it.field == TagValueField.GENRE }.sortedBy { it.ordinal }.map { it.value })
            .containsExactly("Jazz", "Fusion").inOrder()
        assertThat(values.filter { it.field == TagValueField.COMPOSER }.map { it.value }).containsExactly("C")
    }

    @Test
    fun `tag ratings update TAG rows only, and an ignored value leaves the rating unchanged`() = runBlocking<Unit> {
        addMainRoot()
        val tree = FakeFileTreeSource(mapOf("tree://main" to listOf(file("doc://Song.flac", "Song.flac"))))
        db.scanner(tree, tagExtractor = CountingTagExtractor(default = richTags(rating = 6))).scanAll()
        val id = db.songDao().findByIdentity(1, "Song.flac", 0)!!.id

        // Unusable tag value (null) → unchanged.
        db.scanner(tree, tagExtractor = CountingTagExtractor(default = richTags(rating = null))).scanAll(ScanMode.FULL)
        assertThat(db.songDao().findByIdentity(1, "Song.flac", 0)!!.rating).isEqualTo(6)

        // A new tag value replaces a TAG rating.
        db.scanner(tree, tagExtractor = CountingTagExtractor(default = richTags(rating = 2))).scanAll(ScanMode.FULL)
        assertThat(db.songDao().findByIdentity(1, "Song.flac", 0)!!.rating).isEqualTo(2)

        // Once the user rates in-app, scans never overwrite it.
        db.songDao().setRating(id, 9, updatedAt = 1L)
        db.scanner(tree, tagExtractor = CountingTagExtractor(default = richTags(rating = 4))).scanAll(ScanMode.FULL)
        val song = db.songDao().findByIdentity(1, "Song.flac", 0)!!
        assertThat(song.rating).isEqualTo(9)
        assertThat(song.ratingSource).isEqualTo(RatingSource.USER)
    }

    private val blockCue = EmbeddedCue(blockTracks = listOf(1 to 0L, 2 to 61_000L, 3 to 125_133L))

    private fun imageTags(cue: EmbeddedCue?) =
        richTags().copy(title = "Image", album = "Live", durationMs = 300_000, embeddedCue = cue)

    private val imageTree = FakeFileTreeSource(mapOf("tree://main" to listOf(file("doc://Image.flac", "Image.flac"))))

    @Test
    fun `an embedded CUESHEET block makes exact child rows and hides the source`() = runBlocking<Unit> {
        addMainRoot()
        db.scanner(imageTree, tagExtractor = CountingTagExtractor(default = imageTags(blockCue))).scanAll()

        val children = db.songDao().observeAll().first().filter { it.isCueChild }.sortedBy { it.cueTrackNo }
        assertThat(children.map { it.cueStartMs }).containsExactly(0L, 61_000L, 125_133L).inOrder()
        assertThat(children.map { it.cueEndMs }).containsExactly(61_000L, 125_133L, 300_000L).inOrder()
        assertThat(children.map { it.title }).containsExactly("Track 1", "Track 2", "Track 3").inOrder()
        // Gapless by construction: each child ends exactly where the next starts.
        children.zipWithNext().forEach { (a, b) -> assertThat(a.cueEndMs).isEqualTo(b.cueStartMs) }
        assertThat(children.map { it.normKey }).containsExactly("image#01", "image#02", "image#03").inOrder()
        assertThat(children.all { it.bitDepth == 24 && it.rgAlbumGain == -7f && it.tagBpm == 126.5f }).isTrue()
        // Children inherit the source's list values.
        val childArtists = db.songTagValueDao().getForSong(children[0].id).filter { it.field == TagValueField.ARTIST }
        assertThat(childArtists.sortedBy { it.ordinal }.map { it.value }).containsExactly("A", "B").inOrder()
        assertThat(db.songDao().findByIdentity(1, "Image.flac", 0)!!.isCueSource).isTrue()
    }

    @Test
    fun `a QUICK rescan keeps embedded cue children present and the source hidden`() = runBlocking<Unit> {
        addMainRoot()
        val extractor = CountingTagExtractor(
            byDocUri = mapOf("doc://Image.flac" to imageTags(blockCue)),
            default = tags(),
        )
        val tree = FakeFileTreeSource(
            mapOf(
                "tree://main" to listOf(
                    file("doc://Image.flac", "Image.flac"),
                    file("doc://Other.flac", "Other.flac"),
                ),
            ),
        )
        db.scanner(tree, tagExtractor = extractor).scanAll()
        extractor.reads.clear()

        db.scanner(tree, tagExtractor = extractor).scanAll(ScanMode.QUICK)

        assertThat(db.songDao().observeMissing().first()).isEmpty()
        val visible = db.songDao().observeAll().first()
        assertThat(visible.filter { it.isCueChild }).hasSize(3)
        assertThat(visible.none { it.fileName == "Image.flac" && !it.isCueChild }).isTrue()
        // Only the cue source is re-read for its embedded sheet; the unchanged plain file is not.
        assertThat(extractor.reads).containsExactly("doc://Image.flac")
    }

    @Test
    fun `an embedded CUESHEET tag gives titled children`() = runBlocking<Unit> {
        addMainRoot()
        val text = "TITLE \"Live\"\nTRACK 01 AUDIO\n TITLE \"One\"\n INDEX 01 00:00:00\nTRACK 02 AUDIO\n TITLE \"Two\"\n INDEX 01 02:00:00\n"
        db.scanner(imageTree, tagExtractor = CountingTagExtractor(default = imageTags(EmbeddedCue(text = text)))).scanAll()

        val children = db.songDao().observeAll().first().filter { it.isCueChild }.sortedBy { it.cueTrackNo }
        assertThat(children.map { it.title }).containsExactly("One", "Two").inOrder()
        assertThat(children.map { it.cueStartMs }).containsExactly(0L, 120_000L).inOrder()
    }

    private val sidecarText = """
        TITLE "Sidecar"
        FILE "Image.flac" WAVE
          TRACK 01 AUDIO
            TITLE "S1"
            INDEX 01 00:00:00
          TRACK 02 AUDIO
            TITLE "S2"
            INDEX 01 02:30:00
    """.trimIndent()

    private val bothTree = FakeFileTreeSource(
        mapOf("tree://main" to listOf(file("doc://Image.flac", "Image.flac"), file("doc://Image.cue", "Image.cue"))),
        contents = mapOf("doc://Image.cue" to sidecarText.toByteArray()),
    )

    @Test
    fun `sidecar wins over embedded by default`() = runBlocking<Unit> {
        addMainRoot()
        db.scanner(bothTree, tagExtractor = CountingTagExtractor(default = imageTags(blockCue))).scanAll()

        val children = db.songDao().observeAll().first().filter { it.isCueChild }.sortedBy { it.cueTrackNo }
        assertThat(children.map { it.title }).containsExactly("S1", "S2").inOrder()
        assertThat(children[1].cueStartMs).isEqualTo(150_000L)
    }

    @Test
    fun `embedded wins when the precedence setting says so`() = runBlocking<Unit> {
        addMainRoot()
        val settings = fakeSettingsRepository(extras = mapOf(CUE_SOURCE_PRECEDENCE_KEY to CUE_SOURCE_EMBEDDED))
        db.scanner(bothTree, tagExtractor = CountingTagExtractor(default = imageTags(blockCue)), settings = settings).scanAll()

        val children = db.songDao().observeAll().first().filter { it.isCueChild }.sortedBy { it.cueTrackNo }
        assertThat(children.map { it.cueStartMs }).containsExactly(0L, 61_000L, 125_133L).inOrder()
    }

    @Test
    fun `the preferred embedded source falls back to the sidecar when the file has none`() = runBlocking<Unit> {
        addMainRoot()
        val settings = fakeSettingsRepository(extras = mapOf(CUE_SOURCE_PRECEDENCE_KEY to CUE_SOURCE_EMBEDDED))
        db.scanner(bothTree, tagExtractor = CountingTagExtractor(default = imageTags(null)), settings = settings).scanAll()

        val children = db.songDao().observeAll().first().filter { it.isCueChild }.sortedBy { it.cueTrackNo }
        assertThat(children.map { it.title }).containsExactly("S1", "S2").inOrder()
    }

    @Test
    fun `cue-split off ignores embedded cues`() = runBlocking<Unit> {
        addMainRoot()
        val settings = fakeSettingsRepository(preferCueSplit = false)
        db.scanner(imageTree, tagExtractor = CountingTagExtractor(default = imageTags(blockCue)), settings = settings).scanAll()

        val visible = db.songDao().observeAll().first()
        assertThat(visible.map { it.fileName to it.isCueChild }).containsExactly("Image.flac" to false)
    }
}
