package dev.trackforge.player.core.data.scan

import dev.trackforge.player.core.common.VariantMatching
import dev.trackforge.player.core.settings.SettingsRegistry
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.flowOf

// Shared by FolderScannerTest (mocked DAOs) and FolderScannerRoomIntegrationTest (real Room DB).
// Top-level `private` classes are only file-scoped for functions/properties in Kotlin, not
// classes — two files each declaring "private class FakeFileTreeSource" in the same package is a
// genuine JVM class-name collision, not two independent privates. Hence one shared file.

internal fun dir(docUri: String, name: String) = FileTreeEntry(name, docUri, isDirectory = true, size = 0, mtime = 0)
internal fun file(docUri: String, name: String) = FileTreeEntry(name, docUri, isDirectory = false, size = 4096, mtime = 1_700_000_000L)

internal class FakeFileTreeSource(
    private val tree: Map<String, List<FileTreeEntry>>,
    private val contents: Map<String, ByteArray> = emptyMap(),
) : FileTreeSource {
    override suspend fun listChildren(treeUri: String): List<FileTreeEntry> = tree[treeUri].orEmpty()
    override suspend fun readBytes(docUri: String): ByteArray? = contents[docUri]
}

internal class NullTagExtractor : TagExtractor {
    override suspend fun extract(docUri: String): ExtractedTags? = null
}

/** In-memory stand-in with the declared defaults — no DB, no mock stubbing needed for scanner tests. */
internal fun fakeSettingsRepository(
    instrumentalSuffixes: List<String> = VariantMatching.DEFAULT_INSTRUMENTAL_SUFFIXES,
    stemsSuffixes: List<String> = VariantMatching.DEFAULT_STEMS_SUFFIXES,
    lenientLeadingTrackNumbers: Boolean = false,
    respectNoMedia: Boolean = true,
    ignorePatterns: List<String> = emptyList(),
    minimumDurationFilterEnabled: Boolean = false,
    minimumDurationSeconds: Int = 0,
    preferCueSplit: Boolean = true,
    hideCueSource: Boolean = true,
    statsCountThresholdPercent: Int = 50,
    statsCountThresholdMinutes: Int = 4,
): SettingsRepository = object : SettingsRepository {
    override fun observeValue(key: String) =
        flowOf(SettingsRegistry.get(key)?.defaultValue.orEmpty())

    override suspend fun setValue(key: String, value: String) = Unit

    override val instrumentalSuffixes = flowOf(instrumentalSuffixes)
    override val stemsSuffixes = flowOf(stemsSuffixes)
    override val lenientIgnoreLeadingTrackNumbers = flowOf(lenientLeadingTrackNumbers)
    override val respectNoMedia = flowOf(respectNoMedia)
    override val ignorePatterns = flowOf(ignorePatterns)
    override val minimumDurationFilterEnabled = flowOf(minimumDurationFilterEnabled)
    override val minimumDurationSeconds = flowOf(minimumDurationSeconds)
    override val preferCueSplit = flowOf(preferCueSplit)
    override val hideCueSource = flowOf(hideCueSource)
    override val statsCountThresholdPercent = flowOf(statsCountThresholdPercent)
    override val statsCountThresholdMinutes = flowOf(statsCountThresholdMinutes)

    override suspend fun setInstrumentalSuffixes(value: List<String>) = Unit
    override suspend fun setStemsSuffixes(value: List<String>) = Unit
    override suspend fun setLenientIgnoreLeadingTrackNumbers(value: Boolean) = Unit
    override suspend fun setRespectNoMedia(value: Boolean) = Unit
    override suspend fun setIgnorePatterns(value: List<String>) = Unit
    override suspend fun setMinimumDurationFilterEnabled(value: Boolean) = Unit
    override suspend fun setMinimumDurationSeconds(value: Int) = Unit
    override suspend fun setPreferCueSplit(value: Boolean) = Unit
    override suspend fun setHideCueSource(value: Boolean) = Unit
    override suspend fun setStatsCountThresholdPercent(value: Int) = Unit
    override suspend fun setStatsCountThresholdMinutes(value: Int) = Unit
}
