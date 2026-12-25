package dev.trackforge.player.core.data.plex

import dev.trackforge.player.core.data.scan.ExtractedTags
import dev.trackforge.player.core.data.scan.FileTreeEntry
import dev.trackforge.player.core.data.scan.FileTreeSource
import dev.trackforge.player.core.data.scan.RootAccess
import dev.trackforge.player.core.data.scan.SafFileTreeSource
import dev.trackforge.player.core.data.scan.SafRootAccess
import dev.trackforge.player.core.data.scan.TagExtractor
import dev.trackforge.player.core.data.scan.TagLibTagExtractor
import dev.trackforge.player.core.data.scan.TreeQueryException
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import javax.inject.Inject
import javax.inject.Singleton

// BN-460: the scanner's three storage seams, sending Plex URIs to PlexLibrary and the rest to SAF.

/** Plex files are read-only, and Plex lists audio only: no `.lrc`, `.cue` or cover sidecars. */
@Singleton
class RoutingFileTreeSource internal constructor(
    private val local: FileTreeSource,
    private val plex: PlexLibrary,
) : FileTreeSource {
    @Inject
    constructor(local: SafFileTreeSource, plex: PlexLibrary) : this(local as FileTreeSource, plex)

    override suspend fun beginScan() {
        plex.beginScan()
        local.beginScan()
    }

    override suspend fun listChildren(treeUri: String): List<FileTreeEntry> =
        if (PlexUris.isPlex(treeUri)) plex.listChildren(treeUri) else local.listChildren(treeUri)

    override suspend fun readBytes(docUri: String): ByteArray? =
        if (PlexUris.isPlex(docUri)) null else local.readBytes(docUri)

    override suspend fun writeBytes(docUri: String, bytes: ByteArray): Boolean =
        !PlexUris.isPlex(docUri) && local.writeBytes(docUri, bytes)

    override suspend fun delete(docUri: String): Boolean = !PlexUris.isPlex(docUri) && local.delete(docUri)

    override suspend fun readSibling(docUri: String, name: String): ByteArray? =
        if (PlexUris.isPlex(docUri)) null else local.readSibling(docUri, name)

    override suspend fun writeSibling(docUri: String, name: String, bytes: ByteArray): Boolean =
        !PlexUris.isPlex(docUri) && local.writeSibling(docUri, name, bytes)
}

@Singleton
class RoutingRootAccess internal constructor(
    private val local: RootAccess,
    private val sessions: PlexSessionStore,
    private val plex: PlexLibrary,
) : RootAccess {
    @Inject
    constructor(local: SafRootAccess, sessions: PlexSessionStore, plex: PlexLibrary) : this(local as RootAccess, sessions, plex)

    /** For Plex only "still signed in to that server": the scan itself finds out whether it answers. */
    override suspend fun check(root: Root): RootAvailability {
        val ref = PlexUris.parse(root.treeUri) ?: return local.check(root)
        return if (sessions.server(ref.serverId) != null) RootAvailability.OK else RootAvailability.PERMISSION_LOST
    }

    override suspend fun probe(root: Root): Boolean =
        if (PlexUris.isPlex(root.treeUri)) plex.isReachable(root.treeUri) else local.probe(root)

    override fun release(treeUri: String) {
        if (!PlexUris.isPlex(treeUri)) local.release(treeUri)
    }
}

/**
 * Reads Plex files with the same tag reader, over range requests. A file it cannot parse gets
 * Plex's own title, artist, album and duration.
 */
@Singleton
class RoutingTagExtractor internal constructor(
    private val reader: TagExtractor,
    private val plex: PlexLibrary,
) : TagExtractor {
    @Inject
    constructor(reader: TagLibTagExtractor, plex: PlexLibrary) : this(reader as TagExtractor, plex)

    override suspend fun extract(docUri: String): ExtractedTags? =
        if (PlexUris.isPlex(docUri)) extractPlex(docUri, scanning = false) else reader.extract(docUri)

    override suspend fun extractForScan(docUri: String): ExtractedTags? =
        if (PlexUris.isPlex(docUri)) extractPlex(docUri, scanning = true) else reader.extractForScan(docUri)

    override suspend fun extractListed(docUri: String): ExtractedTags? =
        if (PlexUris.isPlex(docUri)) plex.part(docUri)?.takeIf { it.durationMs > 0 }?.toTags() else null

    /** Plex lists the duration, so matching thousands of stems opens none of them (BN-462). */
    override suspend fun extractForVariantScan(docUri: String): ExtractedTags? {
        if (!PlexUris.isPlex(docUri)) return reader.extractForVariantScan(docUri)
        return extractListed(docUri) ?: extractForScan(docUri)
    }

    private suspend fun extractPlex(docUri: String, scanning: Boolean): ExtractedTags? {
        val failuresBefore = plex.readFailures(docUri)
        val tags = reader.extract(docUri)
        val complete = plex.readFailures(docUri) == failuresBefore
        if (tags != null && complete && tags.durationMs > 0) return tags
        // The server going away mid-scan must stop the scan of this root: writing rows without
        // tags would look like finished work to the next quick scan ([R5-10], [R5-17]).
        if (scanning && !complete && !plex.isReachable(docUri)) {
            throw TreeQueryException(TreeQueryException.Kind.UNAVAILABLE, "The Plex server stopped answering")
        }
        val part = runCatching { plex.part(docUri) }.getOrNull()
        if (tags != null && complete) return tags.copy(durationMs = part?.durationMs ?: 0L)
        return part?.toTags() ?: tags
    }

    private fun PlexPart.toTags() = ExtractedTags(
        title = title, artist = artist, albumArtist = albumArtist, album = album,
        trackNo = trackNo, trackTotal = null, discNo = discNo, year = null,
        genre = null, composer = null, comment = null, durationMs = durationMs,
        codec = null, sampleRate = null, bitrate = null, channels = null, hasEmbeddedArt = thumb != null,
    )
}
