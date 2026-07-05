package dev.trackforge.player.core.data.health

import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Song
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §5 Library Health surface. Issue rows come from the scanner; the missing-files bucket derives
 * straight from songs.missing so it can never disagree with the scanner's reconciliation.
 * Locate/Rebind actions are UI-driven (SAF re-pick) and land with the Library Health screen.
 */
interface LibraryHealthRepository {
    fun observeIssues(): Flow<List<LibraryHealthIssue>>
    fun observeMissingSongs(): Flow<List<Song>>
    suspend fun ignoreIssue(issueId: Long)
}

@Singleton
class DefaultLibraryHealthRepository @Inject constructor(
    private val libraryHealthDao: LibraryHealthDao,
    private val songDao: SongDao,
) : LibraryHealthRepository {
    override fun observeIssues(): Flow<List<LibraryHealthIssue>> = libraryHealthDao.observeActive()
    override fun observeMissingSongs(): Flow<List<Song>> = songDao.observeMissing()
    override suspend fun ignoreIssue(issueId: Long) = libraryHealthDao.ignore(issueId)
}
