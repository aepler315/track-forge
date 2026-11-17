package dev.trackforge.player.app

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.trackforge.player.core.database.dao.FolderDao
import dev.trackforge.player.core.database.dao.RootDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.data.playback.PlaybackController

/** Debug-only access to the live database connection used by device fixtures. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PlaybackTestEntryPoint {
    fun songDao(): SongDao
    fun variantDao(): VariantDao
    fun rootDao(): RootDao
    fun folderDao(): FolderDao
    fun playbackController(): PlaybackController
}