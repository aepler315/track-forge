package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Typed key-value settings store (§4/§19), string-encoded per the ratified schema. */
@Entity(tableName = "settings")
data class SettingEntry(
    @PrimaryKey val settingKey: String,
    val value: String,
)
