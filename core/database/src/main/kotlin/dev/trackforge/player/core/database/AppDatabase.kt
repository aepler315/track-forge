package dev.trackforge.player.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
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
import dev.trackforge.player.core.model.DailyStat
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Lyrics
import dev.trackforge.player.core.model.PlayEvent
import dev.trackforge.player.core.model.PlaybackState
import dev.trackforge.player.core.model.Playlist
import dev.trackforge.player.core.model.PlaylistItem
import dev.trackforge.player.core.model.PracticeLoop
import dev.trackforge.player.core.model.PracticeMarker
import dev.trackforge.player.core.model.PracticeState
import dev.trackforge.player.core.model.QueueItem
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.SavedMix
import dev.trackforge.player.core.model.SettingEntry
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.Stem
import dev.trackforge.player.core.model.StemProfile
import dev.trackforge.player.core.model.StemRegistryEntry
import dev.trackforge.player.core.model.StemSet
import dev.trackforge.player.core.model.TagBackup
import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.FolderRule
import dev.trackforge.player.core.model.HealthIgnore
import dev.trackforge.player.core.model.SongTagValue
import dev.trackforge.player.core.model.VariantOverride
import dev.trackforge.player.core.model.RecentHidden
import dev.trackforge.player.core.model.SongCounter

@Database(
    entities = [
        Root::class,
        Folder::class,
        Song::class,
        Variant::class,
        StemSet::class,
        Stem::class,
        StemRegistryEntry::class,
        SettingEntry::class,
        QueueItem::class,
        PlaybackState::class,
        Playlist::class,
        PlaylistItem::class,
        SearchIndexEntry::class,
        PlayEvent::class,
        DailyStat::class,
        LibraryHealthIssue::class,
        PracticeLoop::class,
        PracticeMarker::class,
        PracticeState::class,
        SavedMix::class,
        StemProfile::class,
        TagBackup::class,
        Lyrics::class,
        FolderRule::class,
        SongTagValue::class,
        VariantOverride::class,
        HealthIgnore::class,
        SongCounter::class,
        RecentHidden::class,
    ],
    views = [SongResolved::class],
    version = AppDatabase.VERSION,
    // Schema JSONs land in core/database/schemas/ (room.schemaLocation KSP arg). Every bump
    // must ship a real Migration registered in AppMigrations — enforced by AppMigrationsTest;
    // the production builder has no destructive fallback (DatabaseModule).
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    companion object {
        /** Single source of truth for the schema version (annotation + migration gate test). */
        const val VERSION = 13
    }

    abstract fun rootDao(): RootDao
    abstract fun folderDao(): FolderDao
    abstract fun songDao(): SongDao
    abstract fun variantDao(): VariantDao
    abstract fun stemSetDao(): StemSetDao
    abstract fun stemDao(): StemDao
    abstract fun stemRegistryDao(): StemRegistryDao
    abstract fun settingsDao(): SettingsDao
    abstract fun queueDao(): QueueDao
    abstract fun playbackStateDao(): PlaybackStateDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playlistItemDao(): PlaylistItemDao
    abstract fun searchDao(): SearchDao
    abstract fun playEventDao(): PlayEventDao
    abstract fun dailyStatsDao(): DailyStatsDao
    abstract fun libraryHealthDao(): LibraryHealthDao
    abstract fun practiceLoopDao(): PracticeLoopDao
    abstract fun practiceMarkerDao(): PracticeMarkerDao
    abstract fun practiceStateDao(): PracticeStateDao
    abstract fun savedMixDao(): SavedMixDao
    abstract fun stemProfileDao(): StemProfileDao
    abstract fun tagBackupDao(): TagBackupDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun folderRuleDao(): FolderRuleDao
    abstract fun songTagValueDao(): SongTagValueDao
    abstract fun variantOverrideDao(): VariantOverrideDao
    abstract fun healthIgnoreDao(): HealthIgnoreDao
    abstract fun songCounterDao(): SongCounterDao
    abstract fun searchIndexDao(): SearchIndexDao
    abstract fun recentHiddenDao(): RecentHiddenDao
}
