package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A SAF-tree library root (§4). Main/instrumental/stems each register their own root. */
@Entity(
    tableName = "roots",
    indices = [Index(value = ["rootKey"], unique = true)],
)
data class Root(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: RootType,
    val treeUri: String,
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
    val watch: Boolean = true,
    /** Per-root variant mapping (§19.1): non-null pins this root to one specific main root instead of the global pair. */
    val mappedMainRootId: Long? = null,
    /**
     * §4 portable tree identity ([RootKeys.derive]): `<volumeUuid>:<tree relPath>` for a
     * path-shaped tree document ID, else `<authority>:<tree documentId>`. Survives re-picking
     * the same tree. UNIQUE; null only for rows that were never keyed (SQLite treats NULLs as
     * distinct, so they never collide).
     */
    val rootKey: String? = null,
    /** Storage volume of a path-shaped tree (`primary`, `1234-ABCD`), null otherwise. */
    val volumeUuid: String? = null,
    val availability: RootAvailability = RootAvailability.OK,
    /** Epoch ms of the last successful enumeration of this tree; null = never. */
    val lastSeenAt: Long? = null,
    /**
     * §5 [R5-21] Remove: the row is soft-disabled (`enabled = false`), hidden from the Music
     * roots list and its persisted grant released. Re-adding a tree with the same [rootKey]
     * clears it and re-enables the row with the same ids. A merely disabled root keeps
     * `removed = false` and stays listed with its Enabled switch off.
     */
    val removed: Boolean = false,
)
