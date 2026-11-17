package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * §18.1 [R18.1-08] Recently played "Remove item" (v13): hides [songId] from the virtual list until
 * its next play after [hiddenAt]; play_events are untouched.
 */
@Entity(tableName = "recent_hidden")
data class RecentHidden(
    @PrimaryKey val songId: Long,
    val hiddenAt: Long,
)
