package dev.trackforge.player.core.data

import android.content.Context
import androidx.work.WorkManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.trackforge.player.core.data.health.DefaultLibraryHealthRepository
import dev.trackforge.player.core.data.health.LibraryHealthRepository
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.AudioEngine
import dev.trackforge.player.core.data.playback.SimulatedAudioEngine
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.MediaMetadataRetrieverTagExtractor
import dev.trackforge.player.core.data.scan.SafFileTreeSource
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.data.search.DefaultSearchRepository
import dev.trackforge.player.core.data.search.SearchRepository
import dev.trackforge.player.core.data.stats.DefaultStatsRepository
import dev.trackforge.player.core.data.stats.StatsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {

    @Binds
    abstract fun bindLibraryRepository(impl: DefaultLibraryRepository): LibraryRepository

    @Binds
    abstract fun bindQueueRepository(impl: DefaultQueueRepository): QueueRepository

    @Binds
    abstract fun bindPlaylistRepository(impl: DefaultPlaylistRepository): PlaylistRepository

    @Binds
    abstract fun bindSearchRepository(impl: DefaultSearchRepository): SearchRepository

    @Binds
    abstract fun bindStatsRepository(impl: DefaultStatsRepository): StatsRepository

    @Binds
    abstract fun bindLibraryHealthRepository(impl: DefaultLibraryHealthRepository): LibraryHealthRepository

    @Binds
    abstract fun bindPracticeRepository(impl: DefaultPracticeRepository): PracticeRepository

    @Binds
    abstract fun bindFileTreeSource(impl: SafFileTreeSource): FileTreeSource

    @Binds
    abstract fun bindTagExtractor(impl: MediaMetadataRetrieverTagExtractor): TagExtractor

    /**
     * M1: simulated position clock. Swap for a native [AudioEngine] binding when FFmpeg/Oboe
     * single-lane open/play is ready (§8) — call sites go through [PlaybackController] only.
     */
    @Binds
    abstract fun bindAudioEngine(impl: SimulatedAudioEngine): AudioEngine

    companion object {
        @Provides
        @Singleton
        fun provideWorkManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)

        @Provides
        @Singleton
        @ApplicationScope
        fun provideApplicationScope(): CoroutineScope =
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
