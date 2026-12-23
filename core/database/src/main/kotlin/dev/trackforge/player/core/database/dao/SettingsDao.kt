package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.SettingEntry
import kotlinx.coroutines.flow.Flow

@Dao
interface SettingsDao {
    @Query("SELECT * FROM settings WHERE settingKey = :key")
    fun observe(key: String): Flow<SettingEntry?>

    @Query("SELECT value FROM settings WHERE settingKey = :key")
    suspend fun getValue(key: String): String?

    @Query("DELETE FROM settings WHERE settingKey = :key")
    suspend fun delete(key: String)

    @Upsert
    suspend fun upsert(entry: SettingEntry)
}
