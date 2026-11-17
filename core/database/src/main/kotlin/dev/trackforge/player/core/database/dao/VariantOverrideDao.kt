package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import dev.trackforge.player.core.model.VariantOverride
import dev.trackforge.player.core.model.VariantOverrideKind

/** §4 `variant_overrides` (§5 Rebind). Storage only for now; the scan does not apply them yet (BN-081). */
@Dao
interface VariantOverrideDao {
    @Query("SELECT * FROM variant_overrides")
    suspend fun getAll(): List<VariantOverride>

    @Query("SELECT * FROM variant_overrides WHERE rootKey = :rootKey")
    suspend fun getByRootKey(rootKey: String): List<VariantOverride>

    @Upsert
    suspend fun upsert(override: VariantOverride)

    @Query("DELETE FROM variant_overrides WHERE kind = :kind AND rootKey = :rootKey AND orphanRelPath = :orphanRelPath")
    suspend fun delete(kind: VariantOverrideKind, rootKey: String, orphanRelPath: String)
}
