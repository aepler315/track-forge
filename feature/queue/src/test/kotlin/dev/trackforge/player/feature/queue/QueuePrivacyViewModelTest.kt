package dev.trackforge.player.feature.queue

import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.*
import dev.trackforge.player.core.data.playback.*
import dev.trackforge.player.core.data.privacy.*
import dev.trackforge.player.core.model.*
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QueuePrivacyViewModelTest {
    @Test fun `hidden mixed queue moves intended stable identities and stays scrubbed without subscribers`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler));val store=ViewModelStore()
        try {
            fun entry(id: Long,folder: Long)=QueueEntry(QueueItem(id,id,id.toInt(),QueueItemSource.APPEND),Song(id=id,folderId=folder,normKey="$id",fileName="$id.wav",docUri="content://$id",title="$id",artist=null,albumArtist=null,album=null,durationMs=1000))
            val entries=listOf(entry(10,2),entry(11,1),entry(12,1))
            val sessions=MutableStateFlow(PlaybackSession(queue=entries,currentEntry=entries[0]))
            val visibility=MutableStateFlow(PrivacyState(revealed=true))
            val controller=mockk<PlaybackController> { every { session } returns sessions }
            val library=mockk<LibraryRepository> { every { observeAllFolders() } returns flowOf(listOf(Folder(id=1,rootId=1,relPath="Public"),Folder(id=2,rootId=1,relPath="Private",flags=FolderFlag.PRIVATE.bit))) }
            val privacy=mockk<PrivacyController> { every { state } returns visibility }
            val repository=mockk<QueueRepository>(relaxed=true)
            val vm=QueueViewModel(repository,controller,PlaybackPresentation(controller,library,privacy,backgroundScope));store.put("queue",vm)
            runCurrent();assertThat(vm.uiState.value.entries).hasSize(3)
            advanceTimeBy(6000);visibility.value=PrivacyState();runCurrent()
            assertThat(vm.uiState.value.entries.map { it.queueItem.id }).containsExactly(11L,12L).inOrder()
            vm.move(0,1);runCurrent();coVerify(exactly=1) { repository.moveItem(11,12) }
            coVerify(exactly=0) { repository.move(any(),any()) }
        } finally { store.clear();Dispatchers.resetMain() }
    }
}
