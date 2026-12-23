package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** §18.1: a song removed from Recently played; it stays hidden until it is played after [hiddenAt]. */
@Entity(tableName = "recent_hidden")
data class RecentHidden(
    @PrimaryKey val songId: Long,
    val hiddenAt: Long,
)
