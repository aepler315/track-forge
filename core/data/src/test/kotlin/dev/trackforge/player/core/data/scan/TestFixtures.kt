package dev.trackforge.player.core.data.scan

// Shared by FolderScannerTest (mocked DAOs) and FolderScannerRoomIntegrationTest (real Room DB).
// Top-level `private` classes are only file-scoped for functions/properties in Kotlin, not
// classes — two files each declaring "private class FakeFileTreeSource" in the same package is a
// genuine JVM class-name collision, not two independent privates. Hence one shared file.

internal fun dir(docUri: String, name: String) = FileTreeEntry(name, docUri, isDirectory = true, size = 0, mtime = 0)
internal fun file(docUri: String, name: String) = FileTreeEntry(name, docUri, isDirectory = false, size = 4096, mtime = 1_700_000_000L)

internal class FakeFileTreeSource(private val tree: Map<String, List<FileTreeEntry>>) : FileTreeSource {
    override suspend fun listChildren(treeUri: String): List<FileTreeEntry> = tree[treeUri].orEmpty()
}

internal class NullTagExtractor : TagExtractor {
    override suspend fun extract(docUri: String): ExtractedTags? = null
}
