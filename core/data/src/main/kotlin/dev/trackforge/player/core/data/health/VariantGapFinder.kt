package dev.trackforge.player.core.data.health

import dev.trackforge.player.core.common.LooseVariantMatcher
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.model.HealthIssueType
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.model.Song
import dev.trackforge.player.core.model.VariantMode
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** An unmatched instrumental file or stem folder that could belong to the song. */
data class VariantCandidate(val issueId: Long, val relPath: String)

/** Why a song has no instrumental or no stems (BN-465). */
data class VariantGap(
    val mode: VariantMode,
    val reason: Reason,
    /** What the matcher looks for below the variant folder; null when the song's path is unknown. */
    val expectedPath: String?,
    val candidates: List<VariantCandidate> = emptyList(),
) {
    enum class Reason {
        /** No enabled Instrumentals / Stems folder. */
        NO_FOLDER,

        /** The folder exists but cannot be read now (PC off, storage unplugged, signed out). */
        FOLDER_UNAVAILABLE,

        /** A scan is running, so the match may still come. */
        SCANNING,
        NO_MATCH,
    }
}

/** Explains a missing variant and attaches a file the user picks for it. */
class VariantGapFinder @Inject constructor(
    private val library: LibraryRepository,
    private val health: LibraryHealthRepository,
    private val scans: ScanScheduler,
) {
    suspend fun explain(song: Song, mode: VariantMode): VariantGap {
        val stems = mode == VariantMode.STEMS
        val type = if (stems) RootType.STEMS else RootType.INSTRUMENTAL
        val roots = library.observeRoots().first().filter { it.type == type && it.enabled && !it.removed }
        val base = song.relPath?.substringBeforeLast('.')
        val expected = base?.let { if (stems) "$it/" else "$it (Instrumental)" }
        if (roots.isEmpty()) return VariantGap(mode, VariantGap.Reason.NO_FOLDER, expected)
        val reason = when {
            scans.observeScanning().first() -> VariantGap.Reason.SCANNING
            roots.all { it.availability != RootAvailability.OK } -> VariantGap.Reason.FOLDER_UNAVAILABLE
            else -> VariantGap.Reason.NO_MATCH
        }
        return VariantGap(mode, reason, expected, candidates(song, stems))
    }

    /** Orphans whose name contains the song's title, the song's own artist folder first. */
    private suspend fun candidates(song: Song, stems: Boolean): List<VariantCandidate> {
        val wanted = if (stems) HealthIssueType.ORPHAN_STEM_SET else HealthIssueType.ORPHAN_INSTRUMENTAL
        val titles = listOfNotNull(song.title, song.relPath?.substringAfterLast('/')?.substringBeforeLast('.'))
            .map { LooseVariantMatcher.title(it) }.filter { it.isNotBlank() }.distinct()
        val artists = listOfNotNull(song.artist, song.albumArtist, song.relPath?.substringBefore('/', ""))
            .map { it.lowercase() }.filter { it.isNotBlank() }
        return health.observeIssues().first()
            .filter { it.type == wanted }
            .mapNotNull { issue ->
                val leaf = issue.relPath.substringAfterLast('/')
                val name = LooseVariantMatcher.title(if (stems) leaf else leaf.substringBeforeLast('.'))
                val sameTitle = name in titles
                if (!sameTitle && titles.none { it.length >= MIN_PARTIAL && it in name }) return@mapNotNull null
                val sameArtist = artists.any { it in issue.relPath.lowercase() }
                Triple(VariantCandidate(issue.id, issue.relPath), sameArtist, sameTitle)
            }
            .sortedWith(compareByDescending<Triple<VariantCandidate, Boolean, Boolean>> { it.second }.thenByDescending { it.third }.thenBy { it.first.relPath })
            .take(MAX_CANDIDATES).map { it.first }
    }

    /** Attaches [candidate] to the song; false when its folder could not be read. */
    suspend fun attach(candidate: VariantCandidate, songId: Long): Boolean {
        health.rebindOrphan(candidate.issueId, songId)
        return health.observeIssues().first().none { it.id == candidate.issueId }
    }

    /** In the foreground: the user is waiting for it, and a remote folder can take a while. */
    fun rescan() = scans.scan(ScanMode.QUICK, ScanTrigger.USER, foreground = true)

    private companion object {
        const val MAX_CANDIDATES = 6

        /** Shorter titles ("1", "Go") are inside too many other names. */
        const val MIN_PARTIAL = 4
    }
}
