package dev.trackforge.player.core.model

import androidx.room.Entity

/** §4 `variant_overrides.kind` (§5 Rebind). */
enum class VariantOverrideKind {
    INSTRUMENTAL,
    STEM_SET,
    INDEX_AS_SONGS,
}

/**
 * §4 `variant_overrides`: a path-keyed user decision about an orphan instrumental / stem set
 * (bind it to a target song, or index the orphan's files as songs), meant to be applied after
 * matching on every scan (§5 Rebind). Target fields are null for [VariantOverrideKind.INDEX_AS_SONGS].
 */
@Entity(tableName = "variant_overrides", primaryKeys = ["kind", "rootKey", "orphanRelPath"])
data class VariantOverride(
    val kind: VariantOverrideKind,
    val rootKey: String,
    val orphanRelPath: String,
    val targetRootKey: String? = null,
    val targetRelPath: String? = null,
    val targetCueTrackNo: Int? = null,
)
