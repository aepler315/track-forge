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
import dev.trackforge.player.core.data.health.LibraryHealthPlaybackReporter
import dev.trackforge.player.core.data.health.LibraryHealthRepository
import dev.trackforge.player.core.data.health.PlaybackHealthReporter
import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.data.playback.AudioEngine
import dev.trackforge.player.core.data.playback.NativeAudioEngine
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.TagLibTagExtractor
import dev.trackforge.player.core.data.scan.SafFileTreeSource
import dev.trackforge.player.core.data.scan.BroadcastVolumeMountSource
import dev.trackforge.player.core.data.scan.DefaultRootRecovery
import dev.trackforge.player.core.data.scan.RootAccess
import dev.trackforge.player.core.data.scan.RootRecovery
import dev.trackforge.player.core.data.scan.VolumeMountSource
import dev.trackforge.player.core.data.scan.RoomScanTransactionRunner
import dev.trackforge.player.core.data.scan.SafRootAccess
import dev.trackforge.player.core.data.scan.ScanTransactionRunner
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.data.search.DefaultSearchRepository
import dev.trackforge.player.core.data.search.SearchRepository
import dev.trackforge.player.core.data.stats.DefaultStatsRepository
import dev.trackforge.player.core.data.stats.StatsRepository
import dev.trackforge.player.core.data.lyrics.DefaultLyricsRepository
import dev.trackforge.player.core.data.lyrics.HttpLrclibClient
import dev.trackforge.player.core.data.lyrics.LrclibClient
import dev.trackforge.player.core.data.lyrics.LyricsRepository
import dev.trackforge.player.core.data.net.HttpTransport
import dev.trackforge.player.core.data.net.UrlConnectionTransport
import dev.trackforge.player.core.data.secrets.AndroidKeystoreKeyProvider
import dev.trackforge.player.core.data.secrets.KeystoreSecretStore
import dev.trackforge.player.core.data.secrets.SecretKeyProvider
import dev.trackforge.player.core.data.secrets.SecretStore
import dev.trackforge.player.core.data.tags.DefaultTagEditorRepository
import dev.trackforge.player.core.data.tags.MetadataLookup
import dev.trackforge.player.core.data.tags.MusicBrainzLookup
import dev.trackforge.player.core.data.tags.TagEditorRepository
import dev.trackforge.player.core.data.waveform.DefaultWaveformPregenerator
import dev.trackforge.player.core.data.waveform.WaveformPregenerator
import dev.trackforge.player.core.settings.CredentialPresence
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
    abstract fun bindRootAccess(impl: SafRootAccess): RootAccess

    @Binds
    abstract fun bindRootRecovery(impl: DefaultRootRecovery): RootRecovery

    @Binds
    abstract fun bindPlaybackHealthReporter(impl: LibraryHealthPlaybackReporter): PlaybackHealthReporter

    @Binds
    abstract fun bindVolumeMountSource(impl: BroadcastVolumeMountSource): VolumeMountSource

    @Binds
    abstract fun bindScanTransactionRunner(impl: RoomScanTransactionRunner): ScanTransactionRunner

    @Binds
    abstract fun bindTagExtractor(impl: TagLibTagExtractor): TagExtractor

    @Binds
    abstract fun bindWaveformPregenerator(impl: DefaultWaveformPregenerator): WaveformPregenerator

    @Binds
    abstract fun bindTagEditorRepository(impl: DefaultTagEditorRepository): TagEditorRepository

    @Binds
    abstract fun bindMetadataLookup(impl: MusicBrainzLookup): MetadataLookup

    @Binds
    abstract fun bindLyricsRepository(impl: DefaultLyricsRepository): LyricsRepository

    @Binds
    abstract fun bindLrclibClient(impl: HttpLrclibClient): LrclibClient

    /** §15 [R15-09] shared online client's network seam (HTTPS only). */
    @Binds
    abstract fun bindHttpTransport(impl: UrlConnectionTransport): HttpTransport

    /** §4 [R4-15] secrets: Keystore AES-GCM under noBackupFilesDir. */
    @Binds
    abstract fun bindSecretStore(impl: KeystoreSecretStore): SecretStore

    @Binds
    abstract fun bindSecretKeyProvider(impl: AndroidKeystoreKeyProvider): SecretKeyProvider

    /** R19-04: settings export asks the SecretStore whether a credential is present. */
    @Binds
    abstract fun bindCredentialPresence(impl: KeystoreSecretStore): CredentialPresence

    /**
     * Production engine: Oboe + decode lane via [NativeAudioEngine]. Unit tests construct
     * [dev.trackforge.player.core.data.playback.SimulatedAudioEngine] manually.
     */
    @Binds
    abstract fun bindAudioEngine(impl: NativeAudioEngine): AudioEngine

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
