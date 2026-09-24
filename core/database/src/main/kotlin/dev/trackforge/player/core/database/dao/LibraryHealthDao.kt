package dev.trackforge.player.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.LibraryHealthIssue
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryHealthDao {
    /** IGNORE on the (type, docUri) unique index — re-flagging on rescan never resets `ignored`. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(issue: LibraryHealthIssue): Long

    @Query("DELETE FROM library_health_issues WHERE type = :type AND docUri = :docUri")
    suspend fun deleteByTypeAndDocUri(type: HealthIssueType, docUri: String)

    @Query("SELECT * FROM library_health_issues WHERE ignored = 0 ORDER BY type, relPath")
    fun observeActive(): Flow<List<LibraryHealthIssue>>

    @Query("SELECT * FROM library_health_issues")
    suspend fun getAll(): List<LibraryHealthIssue>

    @Query("SELECT * FROM library_health_issues WHERE id = :id")
    suspend fun getById(id: Long): LibraryHealthIssue?

    @Query("UPDATE library_health_issues SET ignored = 1 WHERE id = :id")
    suspend fun ignore(id: Long)
}
