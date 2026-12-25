package dev.trackforge.player.core.data.plex

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.TreeQueryException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** The folder tree of one Plex music library, rebuilt from the paths of its files. */
internal class PlexTree(parts: List<PlexPart>) {
    private val byPath = parts.associateBy { it.path }
    private val children = HashMap<String, LinkedHashSet<String>>()

    init {
        for (part in parts) {
            var child = part.path
            while (true) {
                val slash = child.lastIndexOf('/')
                if (slash < 0) break
                val parent = child.substring(0, slash)
                val known = children[parent]
                children.getOrPut(parent) { LinkedHashSet() } += child
                if (known != null) break
                child = parent
            }
        }
    }

    fun part(path: String): PlexPart? = byPath[path]

    /** Child paths of [dir], each with its file (null for a folder). */
    fun list(dir: String): List<Pair<String, PlexPart?>> = children[dir].orEmpty().map { it to byPath[it] }
}

/**
 * The file listings of the user's Plex music libraries (BN-460).
 *
 * Plex has no folder listing with stable file links, so a whole library is listed once per scan
 * and its folder tree is rebuilt from the file paths. The listing is kept on disk: a stored
 * docUri names a path, and playback after a process restart needs the server's current file link
 * for that path without listing the library again.
 */
@Singleton
class PlexLibrary internal constructor(
    private val client: PlexClient,
    private val dir: () -> File,
) {
    @Inject
    constructor(@ApplicationContext context: Context, client: PlexClient) :
        this(client, { File(context.noBackupFilesDir, "plex") })

    private val lock = Mutex()
    private val trees = HashMap<String, PlexTree>()

    /** When each library was last listed (`nanoTime`), as far as it counts for the running scan. */
    private val listedAt = HashMap<String, Long>()
    private val failures = ConcurrentHashMap<String, Int>()

    /** A range read of the file failed for good. */
    fun recordReadFailure(uri: String) {
        failures.merge(uri, 1, Int::plus)
    }

    /** Failed reads of the file since process start; files are read in parallel (`RoutingTagExtractor`). */
    fun readFailures(uri: String): Int = failures[uri] ?: 0

    /** The next listing of each library is a new one; the scan's other folders in it then share it. */
    suspend fun beginScan() = lock.withLock { listedAt.clear() }

    /** Children of a tree or folder URI. The tree itself is listed anew unless this scan just did. */
    suspend fun listChildren(uri: String): List<FileTreeEntry> {
        val ref = PlexUris.parse(uri) ?: throw TreeQueryException(TreeQueryException.Kind.UNAVAILABLE, "Not a Plex folder")
        val tree = try {
            tree(ref, refresh = ref.isTree, reuse = true)
        } catch (e: PlexException) {
            val kind = when (e.kind) {
                PlexException.Kind.UNAUTHORIZED -> TreeQueryException.Kind.PERMISSION_LOST
                else -> TreeQueryException.Kind.UNAVAILABLE
            }
            throw TreeQueryException(kind, e.message ?: "Plex library not readable", e)
        }
        return tree.list(ref.path).map { (path, part) ->
            FileTreeEntry(
                name = path.substringAfterLast('/'),
                docUri = PlexUris.documentUri(uri, path),
                isDirectory = part == null,
                size = part?.size ?: 0L,
                mtime = part?.mtime ?: 0L,
            )
        }
    }

    /** Folders directly inside [folder] of a library that hold music, for the folder picker. */
    suspend fun subfolders(serverId: String, sectionId: String, folder: String): List<String> =
        tree(PlexRef(serverId, sectionId, "", isTree = true), refresh = true)
            .list(PlexUris.normalizePath(folder)).filter { it.second == null }.map { it.first }

    /** The file behind a document URI; null when the last listing does not have it. */
    suspend fun part(uri: String): PlexPart? {
        val ref = PlexUris.parse(uri) ?: return null
        return tree(ref, refresh = false).part(ref.path)
    }

    suspend fun range(uri: String, part: PlexPart, offset: Long, length: Int): ByteArray {
        val ref = PlexUris.parse(uri) ?: throw IOException("Not a Plex file")
        return client.range(ref.serverId, part, offset, length)
    }

    /** The cover Plex shows for a file; null when it has none. */
    suspend fun cover(uri: String): ByteArray? {
        val ref = PlexUris.parse(uri) ?: return null
        return part(uri)?.thumb?.let { client.image(ref.serverId, it) }
    }

    suspend fun isReachable(uri: String): Boolean = PlexUris.parse(uri)?.let { client.isReachable(it.serverId) } ?: false

    private suspend fun tree(ref: PlexRef, refresh: Boolean, reuse: Boolean = false): PlexTree = lock.withLock {
        val key = "${ref.serverId}.${ref.sectionId}"
        val fresh = reuse && listedAt[key]?.let { System.nanoTime() - it < REUSE_NANOS } == true
        if (!refresh || fresh) {
            trees[key]?.let { return@withLock it }
            load(key)?.let { parts -> return@withLock PlexTree(parts).also { trees[key] = it } }
        }
        val parts = client.parts(ref.serverId, ref.sectionId)
        save(key, parts)
        withContext(Dispatchers.Default) { PlexTree(parts) }.also {
            trees[key] = it
            listedAt[key] = System.nanoTime()
        }
    }

    private fun fileFor(key: String) = File(dir(), key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun load(key: String): List<PlexPart>? = withContext(Dispatchers.IO) {
        val file = fileFor(key)
        if (!file.isFile) return@withContext null
        runCatching { file.inputStream().buffered().use { PlexJson.decodeFromStream(PARTS, it) } }
            .onFailure { Timber.w(it, "Stored Plex listing unreadable") }
            .getOrNull()
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun save(key: String, parts: List<PlexPart>) = withContext(Dispatchers.IO) {
        val file = fileFor(key)
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().buffered().use { PlexJson.encodeToStream(PARTS, parts, it) }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("Plex listing not stored")
        }
    }

    private companion object {
        const val REUSE_NANOS = 15 * 60 * 1_000_000_000L
        val PARTS = ListSerializer(PlexPart.serializer())
    }
}
