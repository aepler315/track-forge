package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A user-customizable canonical stem name with display metadata and alias resolution (§10). */
@Entity(tableName = "stem_registry")
data class StemRegistryEntry(
    @PrimaryKey val canonicalName: String,
    val iconKey: String,
    val colorArgb: Int,
    val sortOrder: Int = 0,
    val aliases: List<String> = emptyList(),
)
