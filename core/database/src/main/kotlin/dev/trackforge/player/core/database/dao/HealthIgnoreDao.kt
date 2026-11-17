package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.trackforge.player.core.model.HealthIgnore

/** §4 `health_ignores`: path-keyed Library Health suppressions. */
@Dao
interface HealthIgnoreDao {
    @Query("SELECT * FROM health_ignores")
    suspend fun getAll(): List<HealthIgnore>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(ignore: HealthIgnore)

    @Query("DELETE FROM health_ignores WHERE kind = :kind AND rootKey = :rootKey AND relPath = :relPath")
    suspend fun delete(kind: String, rootKey: String, relPath: String)
}
