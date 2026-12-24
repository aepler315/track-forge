package dev.trackforge.player.app

import android.net.Uri
import dagger.hilt.android.EntryPointAccessors
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.app.nav.NOW_PLAYING_PANE_TAG
import dev.trackforge.player.core.data.playback.PlaybackController
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType
import dev.trackforge.player.feature.nowplaying.MiniPlayerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The §21.3 instrumented smoke: browse → play → variant-switch → practice on a
 * **seeded device** — the layer no Robolectric test can cover.
 *
 * Seeding strategy: the songs' `docUri` points at real PCM WAV files written to
 * the app's external-files dir — `NativeAudioEngine` plays whatever URI is on the
 * row via `ContentResolver.openFileDescriptor`, so `file://` works and no SAF
 * tree grants or scanner run are needed. A matched `VariantType.INSTRUMENTAL`
 * row in the `variants` table is exactly what Now Playing's `hasInstrumental`
 * reads. The seeded root is `watch = false` so the change watcher never observes
 * the fake tree URI.
 *
 * The rows are inserted through the **app's own Room connection** — the DAOs are
 * obtained from the live Hilt graph through a test entry point. Writing through a second
 * in-process connection does NOT invalidate the app's long-lived flows (each
 * Room instance's InvalidationTracker only observes its own connection), so a
 * separately-seeded database would never reach the mini player or Now Playing.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class LibraryPlaybackFlowTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private lateinit var songDao: SongDao
    private lateinit var variantDao: VariantDao
    private lateinit var rootDao: RootDao
    private lateinit var folderDao: FolderDao
    private var mainFile: File? = null
    private var instFile: File? = null
    private var appGraph: Map<String, Any> = emptyMap()

    @Before
    fun seedLibrary(): Unit = runBlocking {
        collectAppGraph()

        val context = compose.activity.applicationContext
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        mainFile = writeWav(File(dir, "The Black.wav"))
        instFile = writeWav(File(dir, "The Black (Instrumental).wav"))
        clearLibrary()
        seed()
        // The launch saw an empty database and may have opened Setup (R18.0-01, BN-262).
        compose.skipSetupIfShown()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        WindowWidth.reset()
        runCatching { clearLibrary() }
        mainFile?.delete()
        instFile?.delete()
    }

    /** Inserts at the front of an empty library: one root/folder/song plus its instrumental variant. */
    private suspend fun seed() {
        val rootId = rootDao.upsert(
            Root(
                type = RootType.MAIN,
                treeUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic",
                watch = false,
            ),
        )
        val folderId = folderDao.upsert(Folder(rootId = rootId, relPath = ""))
        val songId = songDao.upsert(
            Song(
                folderId = folderId,
                normKey = "the black",
                fileName = "The Black.wav",
                docUri = Uri.fromFile(mainFile).toString(),
                title = "The Black",
                artist = "Smoke Test Band",
                albumArtist = "Smoke Test Band",
                album = "Smoke Test Album",
                durationMs = WAV_DURATION_MS,
                codec = "WAV",
                sampleRate = WAV_SAMPLE_RATE,
                bitDepth = 16,
                channels = 1,
                addedAt = System.currentTimeMillis(),
                fileSize = mainFile?.length() ?: 0L,
                fileMtime = mainFile?.lastModified() ?: 0L,
            ),
        )
        variantDao.upsert(
            Variant(
                songId = songId,
                type = VariantType.INSTRUMENTAL,
                docUri = Uri.fromFile(instFile).toString(),
                durationMs = WAV_DURATION_MS,
                status = VariantStatus.OK,
            ),
        )
    }

    /** Idempotent cleanup of leftovers from earlier runs — via the app's own connection. */
    private suspend fun clearLibrary() {
        val stale = songDao.getAllActive()
        stale.forEach { variantDao.deleteBySong(it.id) }
        if (stale.isNotEmpty()) songDao.deleteByIds(stale.map { it.id })
        rootDao.getAll().forEach { root ->
            folderDao.deleteByRoot(root.id)
            rootDao.deleteById(root.id)
        }
    }

    /**
     * Collects the app's Room DAOs through the live singleton Hilt graph.
     * Seeding through these keeps the app-connection invalidation chain intact.
     */
    private fun collectAppGraph() {
        val graph = EntryPointAccessors.fromApplication(
            compose.activity.applicationContext,
            PlaybackTestEntryPoint::class.java,
        )
        songDao = graph.songDao()
        variantDao = graph.variantDao()
        rootDao = graph.rootDao()
        folderDao = graph.folderDao()
        val sink = mutableMapOf<String, Any>()
        sink["PlaybackController"] = graph.playbackController()
        appGraph = sink
    }

    @Test
    fun browse_play_switchVariant_practice() {
        // --- Browse: tab strip → Songs tab shows the seeded row ------------------
        waitUntilText("Songs")
        compose.onNodeWithText("Songs").performClick()
        waitUntilText("The Black")

        // --- Play: tapping the row starts real playback --------------------------
        compose.onNodeWithText("The Black").performClick()
        // The bar duplicates the title text: Songs row + mini player = 2 nodes.
        try {
            compose.waitUntil(20_000) {
                compose.onAllNodesWithText("The Black").fetchSemanticsNodes().size >= 2
            }
        } catch (e: Throwable) {
            val sessionState = (appGraph["PlaybackController"] as? PlaybackController)?.let { c ->
                val s = c.session.value
                val vm = appGraph["MiniPlayerViewModel"] as? MiniPlayerViewModel
                "session(current=${s.currentSong?.title}, playing=${s.isPlaying}, " +
                    "pos=${s.positionMs}) miniUi=${vm?.uiState?.value?.song?.title}"
            }
            throw AssertionError(
                "Mini player never showed: $sessionState tree:\n" +
                    compose.onRoot().printToString().take(4000),
                e,
            )
        }
        waitUntilDesc("Pause") // "Pause" only exists while isPlaying — the engine really started.

        // --- Variant switch: tap-expand the bar → §18.4 pill → Inst --------------
        // MiniPlayer.swipe: a tap with no movement expands Now Playing. The bar's
        // title area sits left of the transport icons at the same vertical center;
        // the icon is a sibling subtree, so it can't be matched as an ancestor.
        // Expanded widths (EMU-X) have no mini player: the Now Playing pane is already open.
        if (compose.onAllNodesWithTag(NOW_PLAYING_PANE_TAG).fetchSemanticsNodes().isEmpty()) {
            val pauseNode = compose.onNodeWithContentDescription("Pause").fetchSemanticsNode()
            val screenWidth = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
            compose.onRoot().performTouchInput {
                click(Offset(screenWidth * 0.4f, pauseNode.boundsInRoot.center.y))
            }
            waitUntilDesc("Minimize") // Now Playing header
        }
        waitUntilText("Main")
        compose.onNodeWithText("Main").assertIsSelected()
        compose.onNodeWithText("Inst").performClick()
        waitUntilSelected("Inst")
        // Engine re-prepared on the instrumental file and the transport recovered.
        waitUntilDesc("Pause")

        openPracticeTools()
        compose.onNodeWithTag("practice-tools").performScrollToNode(hasText("75%"))
        compose.onNodeWithText("75%").performClick()
        waitUntilSelected("75%")
        // Playback survived the DSP tempo re-apply — practice chain is live end-to-end.
        val stillPlaying = compose.onAllNodesWithContentDescription("Pause").fetchSemanticsNodes()
        assertThat(stillPlaying).isNotEmpty()
    }

    /** The practice button, or its menu item on screens too short for the secondary row (R18.4-11). */
    private fun openPracticeTools() {
        // Click can race recomposition from the live position ticker, so retry until the tools show.
        repeat(3) {
            runCatching {
                if (compose.onAllNodesWithContentDescription("Show practice tools").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNodeWithContentDescription("Show practice tools").performClick()
                } else {
                    compose.onNodeWithContentDescription("More options").performClick()
                    waitUntilText("Practice tools", 3_000)
                    compose.onNodeWithText("Practice tools").performClick()
                }
            }
            val open = runCatching {
                compose.waitUntil(6_000) { compose.onAllNodesWithTag("practice-tools").fetchSemanticsNodes().isNotEmpty() }
            }.isSuccess
            if (open) return
        }
        error("Practice tools did not open; tree:\n" + compose.onRoot().printToString().take(3000))
    }

    /** §18.0a [R18.0a-05]: a resize keeps playback, the queue and the browse position. */
    @Test
    fun resize_keepsPlaybackQueueAndBrowsePosition() {
        waitUntilText("Songs")
        compose.onNodeWithText("Songs").performClick()
        waitUntilText("The Black")
        compose.onNodeWithText("The Black").performClick()
        waitUntilDesc("Pause")
        val controller = appGraph["PlaybackController"] as PlaybackController
        val songId = controller.session.value.currentSong?.id
        assertThat(songId).isNotNull()

        listOf(400, 700, 1000, 400).forEach { widthDp ->
            WindowWidth.set(widthDp)
            compose.waitUntil(20_000) {
                runCatching {
                    val expanded = compose.onAllNodesWithTag(NOW_PLAYING_PANE_TAG).fetchSemanticsNodes().isNotEmpty()
                    // The tab: the pane's "playing from" line can say Songs too.
                    compose.onNode(hasText("Songs") and isSelectable()).assertIsSelected()
                    expanded == (widthDp >= 840)
                }.getOrDefault(false)
            }
            assertThat(controller.session.value.currentSong?.id).isEqualTo(songId)
            assertThat(controller.session.value.isPlaying).isTrue()
        }
    }

    private fun waitUntilText(text: String, timeoutMs: Long = 10_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitUntilDesc(desc: String, timeoutMs: Long = 15_000) {
        compose.waitUntil(timeoutMs) {
            compose.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Waits until the node with [text] carries a selected state (pill segments, FilterChips). */
    private fun waitUntilSelected(text: String, timeoutMs: Long = 15_000) {
        compose.waitUntil(timeoutMs) {
            runCatching { compose.onNodeWithText(text).assertIsSelected() }.isSuccess
        }
    }

    /** Scrolls until [text] is composed. After practice tools are open, the "75%" chips live
     * inside the nested 300dp LazyColumn, so swipes anchor to the toggle and target that list.
     * Bounds go stale after every swipe, so each pass re-measures before touching. */
    private fun scrollToText(text: String, maxScrolls: Int = 14) {
        repeat(maxScrolls) {
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            val anchor = compose.onAllNodesWithText("Hide Practice Tools")
                .fetchSemanticsNodes().firstOrNull()
            if (anchor == null) {
                compose.onRoot().performTouchInput { swipeUp() }
            } else {
                val rootBounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
                val innerTop = anchor.boundsInRoot.bottom + 150f
                when {
                    // Bring the practice LazyColumn (300dp below the toggle) on-screen first;
                    // the next pass re-measures with fresh bounds.
                    innerTop > rootBounds.height - 100f ->
                        compose.onRoot().performTouchInput { swipeUp() }
                    else -> compose.onRoot().performTouchInput {
                        swipe(
                            Offset(rootBounds.width / 2f, innerTop),
                            Offset(rootBounds.width / 2f, innerTop - 600f),
                        )
                    }
                }
            }
            compose.waitForIdle()
        }
        try {
            waitUntilText(text)
        } catch (e: Throwable) {
            throw AssertionError(
                "scrollToText($text) failed; tree:\n" + compose.onRoot().printToString().take(4000),
                e,
            )
        }
    }    /** Canonical 44-byte header PCM WAV: mono, 16-bit, [WAV_SAMPLE_RATE] Hz, [WAV_DURATION_MS] of 440 Hz sine. */
    private fun writeWav(file: File, sampleRate: Int = WAV_SAMPLE_RATE): File {
        val frames = (sampleRate * WAV_DURATION_MS / 1000).toInt()
        val dataSize = frames * 2 // mono 16-bit
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()); buf.putInt(36 + dataSize); buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()); buf.putInt(16); buf.putShort(1); buf.putShort(1)
        buf.putInt(sampleRate); buf.putInt(sampleRate * 2); buf.putShort(2); buf.putShort(16)
        buf.put("data".toByteArray()); buf.putInt(dataSize)
        repeat(frames) { i ->
            val t = i.toDouble() / sampleRate
            val fade = if (i < 200) i / 200.0 else 1.0 // tiny fade-in against decoder clicks
            val sample = (Math.sin(2 * Math.PI * 440.0 * t) * 0.2 * fade * Short.MAX_VALUE).toInt().toShort()
            buf.putShort(sample)
        }
        check(buf.remaining() == 0) { "WAV buffer not fully written" }
        file.parentFile?.mkdirs()
        file.writeBytes(buf.array())
        return file
    }

    private companion object {
        const val WAV_SAMPLE_RATE = 44_100
        const val WAV_DURATION_MS = 60_000L
    }
}
