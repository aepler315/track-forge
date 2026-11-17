package dev.trackforge.player.core.data.setup

import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.database.dao.LibraryHealthDao
import dev.trackforge.player.core.database.dao.SongDao
import dev.trackforge.player.core.database.dao.StemSetDao
import dev.trackforge.player.core.database.dao.VariantDao
import dev.trackforge.player.core.model.HealthIssueType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/** §18.0 [R18.0-04], [R18.0-05] Setup scan banner and completion card numbers (BN-214). */
data class SetupSummary(
    val scanning: Boolean = false,
    val songs: Int = 0,
    val instrumentals: Int = 0,
    val stemSets: Int = 0,
    /** Orphan instrumentals + orphan stem sets, listed in Library Health. */
    val orphans: Int = 0,
)

@Singleton
class SetupSummaryRepository @Inject constructor(
    private val songDao: SongDao,
    private val variantDao: VariantDao,
    private val stemSetDao: StemSetDao,
    private val healthDao: LibraryHealthDao,
    private val scans: ScanScheduler,
) {
    fun observe(): Flow<SetupSummary> = combine(
        scans.observeScanning(),
        songDao.observeBrowsableCount(),
        variantDao.observeCount(),
        stemSetDao.observeCount(),
        healthDao.observeActive(),
    ) { scanning, songs, instrumentals, stemSets, issues ->
        SetupSummary(
            scanning = scanning,
            songs = songs,
            instrumentals = instrumentals,
            stemSets = stemSets,
            orphans = issues.count {
                it.type == HealthIssueType.ORPHAN_INSTRUMENTAL || it.type == HealthIssueType.ORPHAN_STEM_SET
            },
        )
    }
}
