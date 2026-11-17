package dev.trackforge.player.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.trackforge.player.core.database.dao.DailyStatsDao
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.LyricsDao
import dev.trackforge.player.core.database.dao.PlayEventDao
import dev.trackforge.player.core.database.dao.PlaybackStateDao
import dev.trackforge.player.core.database.dao.PlaylistDao
import dev.trackforge.player.core.database.dao.PlaylistItemDao
import dev.trackforge.player.core.database.dao.PracticeLoopDao
import dev.trackforge.player.core.database.dao.PracticeMarkerDao
import dev.trackforge.player.core.database.dao.PracticeStateDao
import dev.trackforge.player.core.database.dao.QueueDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SavedMixDao
import dev.trackforge.player.core.database.dao.SearchDao
import dev.trackforge.player.core.database.dao.SettingsDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemDao
import dev.trackforge.player.core.database.dao.StemProfileDao
import dev.trackforge.player.core.database.dao.StemRegistryDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.TagBackupDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.database.dao.FolderRuleDao
import dev.trackforge.player.core.database.dao.HealthIgnoreDao
import dev.trackforge.player.core.database.dao.SongTagValueDao
import dev.trackforge.player.core.database.dao.VariantOverrideDao
import dev.trackforge.player.core.database.dao.RecentHiddenDao
import dev.trackforge.player.core.database.dao.SearchIndexDao
import dev.trackforge.player.core.database.dao.SongCounterDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAppDatabase(
        @ApplicationContext context: Context,
        // Deferred Provider so the seeding callback can reach the DAOs of the very database
        // it's a callback on, without a circular constructor dependency.
        databaseProvider: Provider<AppDatabase>,
        // Defaulted for direct (test) callers; Hilt always passes the singleton's provider.
        tagBackupRelocator: Provider<TagBackupRelocator> = Provider {
            TagBackupRelocator(databaseProvider.get(), TagBackupFiles(context.noBackupFilesDir))
        },
    ): AppDatabase {
        // Plan v1.1 §4.1: refuse a database from a newer build [R4.1-04] and copy the file set
        // before any migration runs [R4.1-05], all before Room opens it. getDatabasePath keeps
        // the instrumentation runner's isolated database name working. The guard runs at the
        // first open (a Room query executor), never here: this provider runs on the main thread
        // during Application.onCreate, and §21.1 [R21.1-10] forbids main-thread disk reads (BN-210).
        val guard = {
            DatabaseOpenGuard(
                targetVersion = AppDatabase.VERSION,
                backupDir = File(context.noBackupFilesDir, DatabaseOpenGuard.BACKUP_DIR_NAME),
            ).check(context.getDatabasePath(DATABASE_NAME))
            Unit
        }
        return buildAppDatabase(context, databaseProvider, tagBackupRelocator, guard)
    }

    const val DATABASE_NAME = "trackforge.db"

    private fun buildAppDatabase(
        context: Context,
        databaseProvider: Provider<AppDatabase>,
        tagBackupRelocator: Provider<TagBackupRelocator>,
        guard: () -> Unit,
    ): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, DATABASE_NAME)
        .openHelperFactory(GuardedOpenHelperFactory(FrameworkSQLiteOpenHelperFactory(), guard))
        // Migrations are explicit (no destructive fallback): an unmapped version bump crashes
        // loudly at first DB access instead of silently wiping user data. AppMigrationsTest
        // enforces that every bump ships a contiguous migration chain from schema v9; historical
        // dev-build schemas (v3) migrate onto v9 first.
        .addMigrations(*AppMigrations.REGISTERED)
        .addCallback(object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val database = databaseProvider.get()
                    database.stemRegistryDao().upsertAll(DefaultStemRegistry.seed())
                    DefaultStemProfiles.seed().forEach { database.stemProfileDao().upsert(it) }
                }
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                // v13 one-shot (§4 tag_backups): BLOB rows parked by Migration12To13 become files.
                // Off the open path; the tag editor awaits the same relocator before reading.
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runCatching { tagBackupRelocator.get().relocateIfNeeded() }
                        .onFailure { android.util.Log.e("TrackForgeDb", "Tag backup relocation failed", it) }
                }
            }
        })
        .build()

    /** §4 / §15 tag-backup blob files under noBackupFilesDir (excluded from Auto Backup). */
    @Provides
    @Singleton
    fun provideTagBackupFiles(@ApplicationContext context: Context): TagBackupFiles =
        TagBackupFiles(context.noBackupFilesDir)

    @Provides
    @Singleton
    fun provideTagBackupRelocator(database: AppDatabase, files: TagBackupFiles): TagBackupRelocator =
        TagBackupRelocator(database, files)

    @Provides
    fun provideRootDao(database: AppDatabase): RootDao = database.rootDao()

    @Provides
    fun provideFolderDao(database: AppDatabase): FolderDao = database.folderDao()

    @Provides
    fun provideSongDao(database: AppDatabase): SongDao = database.songDao()

    @Provides
    fun provideVariantDao(database: AppDatabase): VariantDao = database.variantDao()

    @Provides
    fun provideStemSetDao(database: AppDatabase): StemSetDao = database.stemSetDao()

    @Provides
    fun provideStemDao(database: AppDatabase): StemDao = database.stemDao()

    @Provides
    fun provideStemRegistryDao(database: AppDatabase): StemRegistryDao = database.stemRegistryDao()

    @Provides
    fun provideSettingsDao(database: AppDatabase): SettingsDao = database.settingsDao()

    @Provides
    fun provideQueueDao(database: AppDatabase): QueueDao = database.queueDao()

    @Provides
    fun providePlaybackStateDao(database: AppDatabase): PlaybackStateDao = database.playbackStateDao()

    @Provides
    fun providePlaylistDao(database: AppDatabase): PlaylistDao = database.playlistDao()

    @Provides
    fun providePlaylistItemDao(database: AppDatabase): PlaylistItemDao = database.playlistItemDao()

    @Provides
    fun provideSearchDao(database: AppDatabase): SearchDao = database.searchDao()

    @Provides
    fun providePlayEventDao(database: AppDatabase): PlayEventDao = database.playEventDao()

    @Provides
    fun provideDailyStatsDao(database: AppDatabase): DailyStatsDao = database.dailyStatsDao()

    @Provides
    fun provideLibraryHealthDao(database: AppDatabase): LibraryHealthDao = database.libraryHealthDao()

    @Provides
    fun providePracticeLoopDao(database: AppDatabase): PracticeLoopDao = database.practiceLoopDao()

    @Provides
    fun providePracticeMarkerDao(database: AppDatabase): PracticeMarkerDao = database.practiceMarkerDao()

    @Provides
    fun providePracticeStateDao(database: AppDatabase): PracticeStateDao = database.practiceStateDao()

    @Provides
    fun provideSavedMixDao(database: AppDatabase): SavedMixDao = database.savedMixDao()

    @Provides
    fun provideStemProfileDao(database: AppDatabase): StemProfileDao = database.stemProfileDao()

    @Provides
    fun provideTagBackupDao(database: AppDatabase): TagBackupDao = database.tagBackupDao()

    @Provides
    fun provideLyricsDao(database: AppDatabase): LyricsDao = database.lyricsDao()

    @Provides
    fun provideFolderRuleDao(database: AppDatabase): FolderRuleDao = database.folderRuleDao()

    @Provides
    fun provideSongTagValueDao(database: AppDatabase): SongTagValueDao = database.songTagValueDao()

    @Provides
    fun provideVariantOverrideDao(database: AppDatabase): VariantOverrideDao = database.variantOverrideDao()

    @Provides
    fun provideHealthIgnoreDao(database: AppDatabase): HealthIgnoreDao = database.healthIgnoreDao()

    @Provides
    fun provideSongCounterDao(database: AppDatabase): SongCounterDao = database.songCounterDao()

    @Provides
    fun provideSearchIndexDao(database: AppDatabase): SearchIndexDao = database.searchIndexDao()

    @Provides
    fun provideRecentHiddenDao(database: AppDatabase): RecentHiddenDao = database.recentHiddenDao()
}
