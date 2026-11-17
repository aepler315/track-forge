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

    private lateinit var db: AppDatabase
    private lateinit var repository: DefaultQueueRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = DefaultQueueRepository(db.queueDao(), db.playbackStateDao(), db.songDao())
    }

    @After
    fun tearDown() {
        db.close()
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
