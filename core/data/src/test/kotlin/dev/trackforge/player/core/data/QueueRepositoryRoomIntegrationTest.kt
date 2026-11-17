package dev.trackforge.player.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.database.AppDatabase
import dev.trackforge.player.core.model.QueueItemSource
import dev.trackforge.player.core.model.RepeatMode
import dev.trackforge.player.core.model.ShuffleMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * §9: "Play Next inserts after the last Play-Next item; Add to Queue appends." The ordering
 * logic is the one genuinely tricky part of QueueRepository, so this runs it against real Room
 * rather than trusting a mocked DAO to reflect actual persisted order.
 */
@RunWith(RobolectricTestRunner::class)
class QueueRepositoryRoomIntegrationTest {

    private val databaseName = "q.db"
    private lateinit var db: AppDatabase
    private lateinit var repository: DefaultQueueRepository

    @Before
    fun setUp() {
        db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        repository = DefaultQueueRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
        ApplicationProvider.getApplicationContext<android.content.Context>().deleteDatabase(databaseName)
    }

    @Test
    fun `undo restores duplicate song identity and original order without changing playback`() = runBlocking {
        repository.replaceQueue(listOf(1, 1, 2), "list", "test")
        val before = repository.observeQueue().first()
        val token = repository.removeForUndo(before[1].id)!!
        assertThat(repository.restoreRemoved(token)).isTrue()
        assertThat(repository.observeQueue().first()).containsExactlyElementsIn(before).inOrder()
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isEqualTo(before[0].id)
        assertThat(repository.restoreRemoved(token)).isFalse()
    }

    @Test
    fun `undo of current entry leaves playback at its new selection`() = runBlocking {
        repository.replaceQueue(listOf(1, 2), "list", "test")
        val before = repository.observeQueue().first()
        val token = repository.removeForUndo(before[0].id)!!
        assertThat(repository.restoreRemoved(token)).isTrue()
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isEqualTo(before[1].id)
    }

    @Test
    fun `undo cannot resurrect entries after replacement clear or append`() = runBlocking {
        repository.replaceQueue(listOf(1, 2), "list", "test")
        val token = repository.removeForUndo(repository.observeQueue().first().last().id)!!
        repository.replaceQueue(listOf(3), "list", "other")
        assertThat(repository.restoreRemoved(token)).isFalse()
        val cleared = repository.removeForUndo(repository.observeQueue().first().single().id)!!
        repository.clear()
        assertThat(repository.restoreRemoved(cleared)).isFalse()
        repository.addToQueue(4)
        val appended = repository.removeForUndo(repository.observeQueue().first().single().id)!!
        repository.addToQueue(5)
        assertThat(repository.restoreRemoved(appended)).isFalse()
        assertThat(repository.observeQueue().first().map { it.songId }).containsExactly(5L)
        assertThat(repository.removeForUndo(-1)).isNull()
    }

    @Test fun `concurrent state fields survive and stale persistence cannot undo clear`() = runBlocking {
        listOf(async(Dispatchers.Default) { repository.setShuffleMode(ShuffleMode.ALBUM_BLOCKS) },
            async(Dispatchers.Default) { repository.setRepeatMode(RepeatMode.ONE) },
            async(Dispatchers.Default) { repository.setCurrentItem(42,100) }).awaitAll()
        val state=repository.observePlaybackState().first()
        assertThat(state.shuffleMode).isEqualTo(ShuffleMode.ALBUM_BLOCKS)
        assertThat(state.repeatMode).isEqualTo(RepeatMode.ONE)
        repository.clear();repository.updatePosition(42,999)
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isNull()
    }
    @Test fun `batch replacement observers never see partial prefixes and duplicates keep identity`() = runBlocking {
        repository.replaceQueue(listOf(1,1,2),"list","old")
        val seen=java.util.concurrent.CopyOnWriteArrayList<List<Long>>()
        val observer=launch(Dispatchers.Default) { repository.observeQueue().collect { seen += it.map { row -> row.songId } } }
        while(seen.isEmpty()) delay(1)
        val replacement=(1L..100L).toList()
        repository.replaceQueue(replacement,"list","new")
        while(seen.none { it == replacement }) delay(1)
        observer.cancelAndJoin()
        assertThat(seen.all { it==listOf(1L,1L,2L) || it==replacement }).isTrue()
        val queue=repository.observeQueue().first()
        assertThat(queue.map { it.id }.distinct()).hasSize(100)
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isEqualTo(queue.first().id)
    }

    @Test
    fun `play next follows current and ignores historical requests`() = runBlocking {
        repository.playNext(9)
        repository.addToQueue(1)
        repository.addToQueue(2)
        repository.addToQueue(3)
        val current = repository.observeQueue().first()[2]
        repository.setCurrentItem(current.id, 123)
        repository.playNext(4)
        repository.playNext(5)
        assertThat(repository.observeQueue().first().map { it.songId })
            .containsExactly(9L, 1L, 2L, 4L, 5L, 3L).inOrder()
    }

    @Test
    fun `failed append rolls back deletion`() = runBlocking {
        repository.addToQueue(1)
        repository.addToQueue(2)
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_queue BEFORE INSERT ON queue_items WHEN NEW.songId = 3 " +
                "BEGIN SELECT RAISE(ABORT, 'injected failure'); END",
        )
        try { repository.addToQueue(3) } catch (_: Exception) { }
        db.close()
        db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, databaseName).allowMainThreadQueries().build()
        repository = DefaultQueueRepository(db)
        assertThat(repository.observeQueue().first().map { it.songId })
            .containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `concurrent appends retain every item`() = runBlocking {
        (1L..30L).map { id -> async(Dispatchers.Default) { repository.addToQueue(id) } }.awaitAll()
        val queue = repository.observeQueue().first()
        assertThat(queue.map { it.songId }).containsExactlyElementsIn(1L..30L)
        assertThat(queue.map { it.position }).containsExactlyElementsIn(0..29).inOrder()
    }

    @Test
    fun `stable identity reorder and concurrent appends retain every entry`() = runBlocking {
        repository.replaceQueue((1L..5L).toList(), null, null)
        val initial = repository.observeQueue().first()
        val work = (6L..30L).map { id -> async(Dispatchers.Default) { repository.addToQueue(id) } } +
            async(Dispatchers.Default) { repository.moveItem(initial.first().id, initial.last().id) }
        work.awaitAll()
        val queue = repository.observeQueue().first()
        assertThat(queue.map { it.songId }).containsExactlyElementsIn(1L..30L)
        assertThat(queue.map { it.id }.distinct()).hasSize(30)
        assertThat(queue.take(5).map { it.songId }).containsExactly(2L, 3L, 4L, 5L, 1L).inOrder()
    }

    @Test
    fun `remove current selects successor and clear resets current`() = runBlocking {
        repository.addToQueue(1)
        repository.addToQueue(2)
        val queue = repository.observeQueue().first()
        repository.setCurrentItem(queue[0].id, 200)
        repository.remove(queue[0].id)
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isEqualTo(queue[1].id)
        assertThat(repository.observePlaybackState().first().positionMs).isEqualTo(0)
        repository.clear()
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isNull()
    }

    @Test
    fun `add to queue appends, play next inserts after the last play-next item`() = runBlocking {
        repository.addToQueue(songId = 1) // [A1]
        repository.addToQueue(songId = 2) // [A1, A2]
        repository.playNext(songId = 3) // [P3, A1, A2] — no play-next yet, goes to the front
        repository.playNext(songId = 4) // [P3, P4, A1, A2] — after the last play-next item
        repository.addToQueue(songId = 5) // [P3, P4, A1, A2, A5] — appended at the very end

        val queue = repository.observeQueue().first()
        assertThat(queue.map { it.songId }).containsExactly(3L, 4L, 1L, 2L, 5L).inOrder()
        assertThat(queue.map { it.source }).containsExactly(
            QueueItemSource.PLAY_NEXT, QueueItemSource.PLAY_NEXT,
            QueueItemSource.APPEND, QueueItemSource.APPEND, QueueItemSource.APPEND,
        ).inOrder()
        // position is dense and matches read order.
        assertThat(queue.map { it.position }).containsExactly(0, 1, 2, 3, 4).inOrder()
    }

    @Test
    fun `remove and move preserve item identity, not just song order`() = runBlocking {
        repository.addToQueue(songId = 1)
        repository.addToQueue(songId = 2)
        repository.addToQueue(songId = 3)
        val queue = repository.observeQueue().first()
        val secondItemId = queue[1].id

        repository.move(fromPosition = 0, toPosition = 2)
        assertThat(repository.observeQueue().first().map { it.songId }).containsExactly(2L, 3L, 1L).inOrder()

        repository.remove(secondItemId) // removes the original song=2 item, now at position 0
        val afterRemove = repository.observeQueue().first()
        assertThat(afterRemove.map { it.songId }).containsExactly(3L, 1L).inOrder()
        assertThat(afterRemove.map { it.position }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun `play now inserts at the front and becomes the current item`() = runBlocking {
        repository.addToQueue(songId = 1) // [A1]
        repository.addToQueue(songId = 2) // [A1, A2]
        repository.playNow(songId = 9) // [N9, A1, A2] — jumps to the front

        val queue = repository.observeQueue().first()
        assertThat(queue.map { it.songId }).containsExactly(9L, 1L, 2L).inOrder()

        val newItemId = queue.first().id
        val state = repository.observePlaybackState().first()
        assertThat(state.currentQueueItemId).isEqualTo(newItemId)
        assertThat(state.positionMs).isEqualTo(0L)
    }

    @Test
    fun `play next is relative to the current item and immediate mode jumps the block`() = runBlocking {
        repository.addToQueue(songId = 1)
        repository.addToQueue(songId = 2)
        repository.playNext(songId = 3) // [P3, A1, A2]
        val items = repository.observeQueue().first()
        // Make A1 current: the earlier P3 is history and must not anchor new Play Next inserts.
        repository.setCurrentItem(items[1].id, 0L)

        repository.playNext(songId = 4) // [P3, A1*, P4, A2]
        repository.playNext(songId = 5) // [P3, A1*, P4, P5, A2] — after the pending block, in order
        repository.playNext(songId = 6, immediate = true) // [P3, A1*, P6, P4, P5, A2]

        assertThat(repository.observeQueue().first().map { it.songId })
            .containsExactly(3L, 1L, 6L, 4L, 5L, 2L).inOrder()
    }

    @Test
    fun `play in context drops upcoming context rows and keeps up next`() = runBlocking {
        repository.startContext(listOf(1L, 2L, 3L)) // [C1*, C2, C3]
        repository.addToQueue(songId = 9) // Up next sits ahead of the context: [C1*, A9, C2, C3]
        assertThat(repository.observeQueue().first().map { it.songId })
            .containsExactly(1L, 9L, 2L, 3L).inOrder()

        repository.playNow(songId = 7) // [C1, C7*, A9]
        val queue = repository.observeQueue().first()
        assertThat(queue.map { it.songId }).containsExactly(1L, 7L, 9L).inOrder()
        assertThat(queue.map { it.source }).containsExactly(
            QueueItemSource.CONTEXT, QueueItemSource.CONTEXT, QueueItemSource.APPEND,
        ).inOrder()
        assertThat(repository.observePlaybackState().first().currentQueueItemId).isEqualTo(queue[1].id)
        assertThat(queue.map { it.position }).containsExactly(0, 1, 2).inOrder()
    }

    @Test
    fun `append context and reorders keep row identity`() = runBlocking {
        val first = repository.startContext(listOf(1L, 2L, 3L))!!
        val appended = repository.appendContext(songId = 4)
        val ids = repository.observeQueue().first().map { it.id }
        assertThat(ids.last()).isEqualTo(appended)

        repository.reorderUpcoming(listOf(ids[3], ids[1], ids[2]))
        assertThat(repository.observeQueue().first().map { it.songId }).containsExactly(1L, 4L, 2L, 3L).inOrder()
        assertThat(repository.observeQueue().first().first().id).isEqualTo(first)

        repository.reorderAll(listOf(ids[2], ids[0]))
        assertThat(repository.observeQueue().first().map { it.songId }).containsExactly(3L, 1L, 4L, 2L).inOrder()
    }

    @Test
    fun `position checkpoint never moves the current item`() = runBlocking {
        repository.setCurrentItem(queueItemId = 5L, positionMs = 0L)
        repository.setPosition(queueItemId = 4L, positionMs = 9_000L)
        assertThat(repository.observePlaybackState().first().positionMs).isEqualTo(0L)
        repository.setPosition(queueItemId = 5L, positionMs = 9_000L)
        val state = repository.observePlaybackState().first()
        assertThat(state.currentQueueItemId).isEqualTo(5L)
        assertThat(state.positionMs).isEqualTo(9_000L)
    }

    @Test
    fun `playback state persists shuffle, repeat, and current position independently`() = runBlocking {
        repository.setShuffleMode(ShuffleMode.ALBUM_BLOCKS)
        repository.setRepeatMode(RepeatMode.ONE)
        repository.setCurrentItem(queueItemId = 42L, positionMs = 15_000L)

        val state = repository.observePlaybackState().first()
        assertThat(state.shuffleMode).isEqualTo(ShuffleMode.ALBUM_BLOCKS)
        assertThat(state.repeatMode).isEqualTo(RepeatMode.ONE)
        assertThat(state.currentQueueItemId).isEqualTo(42L)
        assertThat(state.positionMs).isEqualTo(15_000L)
    }

    @Test
    fun `playback state persists context type and id`() = runBlocking {
        repository.setContext("album", "4\u0001City of Evil")
        val state = repository.observePlaybackState().first()
        assertThat(state.contextType).isEqualTo("album")
        assertThat(state.contextId).isEqualTo("4\u0001City of Evil")
    }
}
