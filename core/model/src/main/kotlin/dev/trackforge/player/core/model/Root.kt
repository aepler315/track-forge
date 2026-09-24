package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A SAF-tree library root (§4). Main/instrumental/stems each register their own root. */
@Entity(tableName = "roots")
data class Root(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: RootType,
    val treeUri: String,
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
    val watch: Boolean = true,
    /** Per-root variant mapping (§19.1): non-null pins this root to one specific main root instead of the global pair. */
    val mappedMainRootId: Long? = null,
)
