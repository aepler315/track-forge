package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.model.RootType
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What a scan of one picked tree would do, computed before the root is committed (§18.0
 * [R18.0-03] dry-run match preview; BN-262).
 *
 * [included] counts what the scan would take in: audio files for MAIN and Instrumentals, stem-set
 * directories (directories that directly hold audio) for Stems. [ignoredFiles] / [excludedDirs] are
 * what the §5/§19.1 rules drop (ignore globs, dot-directories, `.nomedia`). For a variant root,
 * [matched] / [orphans] are the plan's "N matched / N orphans": candidates whose §6 normKey does or
 * does not match a song in the enabled MAIN roots.
 */
data class ScanDryRunPreview(
    val type: RootType,
    val included: Int = 0,
    val ignoredFiles: Int = 0,
    val excludedDirs: Int = 0,
    val matched: Int = 0,
    val orphans: Int = 0,
    /** Up to [ScanDryRun.SAMPLE] orphan relPaths, so a mismatch in the mirrored tree is visible. */
    val orphanSamples: List<String> = emptyList(),
    /** True when the picked tree itself is excluded by a rule (a `.nomedia` at its top). */
    val rootExcluded: Boolean = false,
    /** Set when the tree could not be listed; nothing else is meaningful then. */
    val error: String? = null,
)

/**
 * Runs the dry-run walk with the same rule filter and the same `VariantMatching.normalizeRelPath`
 * calls as [FolderScanner] (main keys strip Instrumentals + Stems suffixes; instrumental files
 * strip Instrumentals suffixes; stem sets match at directory level with no extension strip). The
 * MAIN side is a dry walk of the enabled MAIN trees rather than the database, because the first
 * main scan may still be running while Setup asks for variant roots.
 *
 * Approximations (scan-time only facts it cannot know without reading tags): the minimum-duration
 * filter, stem-pack directories under MAIN roots, and per-root variant mapping are not applied.
 */
@Singleton
class ScanDryRun @Inject constructor(
    private val fileTreeSource: FileTreeSource,
    private val settings: SettingsRepository,
    private val library: LibraryRepository,
) {
    suspend fun preview(treeUri: String, type: RootType): ScanDryRunPreview {
        val rules = rules()
        return try {
            fileTreeSource.beginScan()
            val walk = fileTreeSource.walkFiltered(treeUri, rules.filter)
            val mainKeys = if (type == RootType.MAIN) {
                emptySet()
            } else {
                library.observeRoots().first()
                    .filter { it.type == RootType.MAIN && it.enabled && !it.removed }
                    .flatMap { root ->
                        // A main tree that cannot be listed contributes no keys (its songs read as orphans).
                        runCatching { fileTreeSource.walkFiltered(root.treeUri, rules.filter).files }.getOrDefault(emptyList())
                    }
                    .map { it.relPath }
                    .let { mainKeys(it, rules) }
            }
            compute(type, walk, mainKeys, rules)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TreeQueryException) {
            ScanDryRunPreview(type, error = e.message ?: "The folder could not be read")
        }
    }

    private suspend fun rules() = Rules(
        instrumentalSuffixes = settings.instrumentalSuffixes.first(),
        stemsSuffixes = settings.stemsSuffixes.first(),
        lenientLeadingTrackNumbers = settings.lenientIgnoreLeadingTrackNumbers.first(),
        filter = ScanFilter(
            respectNoMedia = settings.respectNoMedia.first(),
            ignorePatterns = settings.ignorePatterns.first(),
            minimumDurationMs = null,
        ),
    )

    internal data class Rules(
        val instrumentalSuffixes: List<String>,
        val stemsSuffixes: List<String>,
        val lenientLeadingTrackNumbers: Boolean,
        val filter: ScanFilter,
    )

    companion object {
        const val SAMPLE = 5

        /** MAIN normKeys of [audioRelPaths], as `FolderScanner.mainNormKey` derives them. */
        internal fun mainKeys(audioRelPaths: List<String>, rules: Rules): Set<String> =
            audioRelPaths.filter(::isAudioFile).mapTo(HashSet()) { relPath ->
                VariantMatching.normalizeRelPath(
                    relPath,
                    suffixes = rules.instrumentalSuffixes + rules.stemsSuffixes,
                    stripLeadingTrackNumber = rules.lenientLeadingTrackNumbers,
                )
            }

        internal fun compute(type: RootType, walk: TreeWalk, mainKeys: Set<String>, rules: Rules): ScanDryRunPreview {
            val audio = walk.files.filter { isAudioFile(it.relPath) }
            val base = ScanDryRunPreview(
                type = type,
                ignoredFiles = walk.ignoredFiles.size,
                excludedDirs = walk.excludedDirs.size,
                rootExcluded = walk.rootExcluded,
            )
            val candidates: List<Pair<String, String>> = when (type) {
                RootType.MAIN -> return base.copy(included = audio.size)
                RootType.INSTRUMENTAL -> audio.map { node ->
                    node.relPath to VariantMatching.normalizeRelPath(
                        node.relPath,
                        rules.instrumentalSuffixes,
                        stripLeadingTrackNumber = rules.lenientLeadingTrackNumbers,
                    )
                }
                RootType.STEMS -> {
                    val dirsWithAudio = audio.mapTo(LinkedHashSet()) { parentOf(it.relPath) }
                    walk.directories.filter { it.relPath in dirsWithAudio }.map { dir ->
                        dir.relPath to VariantMatching.normalizeRelPath(
                            dir.relPath,
                            rules.stemsSuffixes,
                            stripLeadingTrackNumber = rules.lenientLeadingTrackNumbers,
                            stripLastSegmentExtension = false,
                        )
                    }
                }
            }
            val (hit, miss) = candidates.partition { (_, key) -> key in mainKeys }
            return base.copy(
                included = candidates.size,
                matched = hit.size,
                orphans = miss.size,
                orphanSamples = miss.take(SAMPLE).map { it.first },
            )
        }
    }
}
