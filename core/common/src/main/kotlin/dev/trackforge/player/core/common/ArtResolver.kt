package dev.trackforge.player.core.common

/**
 * §15 album art. `songs.artSource` stores one of:
 * - `null` — not resolved yet (pre-pipeline rows)
 * - [NONE] — resolved, nothing in the precedence chain
 * - `user:<docUri>` — user-assigned, highest priority ([R15-16])
 * - `embedded:<audioDocUri>` — embedded picture in the audio file
 * - a folder image document URI (named or other folder image, §15 [R15-18])
 *
 * Online art is tag-editor only and never written here by the scanner.
 */
object ArtSource {
    const val NONE = "none"
    const val EMBEDDED_PREFIX = "embedded:"
    const val USER_PREFIX = "user:"

    fun embedded(audioDocUri: String): String = "$EMBEDDED_PREFIX$audioDocUri"

    fun user(docUri: String): String = "$USER_PREFIX$docUri"

    fun isNone(value: String?): Boolean = value == NONE

    fun isResolved(value: String?): Boolean = value != null

    /** Coil model for UI: folder/user URIs load; embedded waits on a fetcher; none/null → placeholder. */
    fun coilModel(value: String?): String? = when {
        value == null || value == NONE -> null
        value.startsWith(EMBEDDED_PREFIX) -> null
        value.startsWith(USER_PREFIX) -> value.removePrefix(USER_PREFIX)
        else -> value
    }

    fun userAssigned(value: String?): String? =
        value?.takeIf { it.startsWith(USER_PREFIX) }
}

/** Legacy input: an image in the song's own folder, no dimensions. */
data class FolderImage(
    val fileName: String,
    val docUri: String,
)

/**
 * One folder-image candidate (§15 [R15-18]). [width]/[height] come from the image header only;
 * 0 means unknown (area 0). [folderDepth] is the depth of the folder holding the image below its
 * library root: 0 = the root folder itself (never used), 1 = a folder directly under the root.
 */
data class ArtCandidate(
    val fileName: String,
    val docUri: String,
    val folderDepth: Int,
    val width: Int = 0,
    val height: Int = 0,
) {
    val area: Long get() = width.coerceAtLeast(0).toLong() * height.coerceAtLeast(0).toLong()
}

/**
 * §15 art selection: precedence user-assigned > embedded > named folder image > other folder image
 * ([R15-16], decision #24), folder selection per [R15-18] / Appendix A [RA-05] [RA-07].
 * Tested by the §21.3 [R21.3-32] corpus in `ArtResolverTest`. BN-436.
 *
 * - Candidates: extensions jpg, jpeg, png, webp (case-insensitive). Dotfiles (incl. AppleDouble
 *   `._*`) are excluded, as are stems that fully match (case-insensitive)
 *   `back|cd|disc|inlay|tray|booklet|matrix|AlbumArtSmall|AlbumArt_.*_Small`.
 * - Named tier: stem in order cover, folder, front, albumart, album; ties by that order, then
 *   extension order (jpg, jpeg, png, webp), then name.
 * - Other tier: largest pixel area; ties by name.
 * - Scope: the song's folder first. The parent is added only when the song folder matches the
 *   disc pattern `^(cd|disc|disk)\s*\d+$` or holds no candidates. Images in a library root folder
 *   (depth 0) are never used. When both folders are in scope (disc folder), the tier decides first
 *   and the song's own folder wins within a tier (BN-436), so a disc folder's `cover.jpg` beats
 *   the album folder's `cover.jpg`, and the album folder's `cover.jpg` beats a disc folder's
 *   unnamed scan.
 */
object ArtResolver {

    /** Extension order for named-tier tie-breaks (§15 R15-18). */
    val IMAGE_EXTENSIONS: List<String> = listOf("jpg", "jpeg", "png", "webp")

    /** Named stems in precedence order ([RA-07]). */
    val NAMED_STEMS: List<String> = listOf("cover", "folder", "front", "albumart", "album")

    private val EXCLUDED_STEM = Regex(
        "^(back|cd|disc|inlay|tray|booklet|matrix|albumartsmall|albumart_.*_small)$",
        RegexOption.IGNORE_CASE,
    )

    /** Appendix A [RA-05] disc-folder pattern, casefolded. */
    val DISC_FOLDER = Regex("""^(cd|disc|disk)\s*\d+$""", RegexOption.IGNORE_CASE)

    /** True for a jpg/jpeg/png/webp file name (extension check only). */
    fun isImageFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    /** True when [fileName] may be used as folder art: image extension, not a dotfile, stem not excluded. */
    fun isCandidate(fileName: String): Boolean {
        val name = fileName.substringAfterLast('/')
        if (name.startsWith('.')) return false
        if (!isImageFile(name)) return false
        return !EXCLUDED_STEM.matches(name.substringBeforeLast('.'))
    }

    fun isDiscFolder(folderName: String): Boolean = DISC_FOLDER.matches(folderName.trim())

    /**
     * Full precedence chain. [songFolderDepth] is the depth of the song's folder (0 = root);
     * [songFolderName] its last path segment; [candidates] the images of the song folder and of
     * its parent (other depths are ignored).
     */
    fun resolve(
        audioDocUri: String,
        hasEmbeddedArt: Boolean,
        candidates: List<ArtCandidate>,
        songFolderDepth: Int,
        songFolderName: String,
        userAssigned: String? = null,
    ): String {
        ArtSource.userAssigned(userAssigned)?.let { return it }
        if (hasEmbeddedArt) return ArtSource.embedded(audioDocUri)
        return selectFolderImage(candidates, songFolderDepth, songFolderName)?.docUri ?: ArtSource.NONE
    }

    /** §15 R15-18 folder selection alone; null when nothing qualifies. */
    fun selectFolderImage(
        candidates: List<ArtCandidate>,
        songFolderDepth: Int,
        songFolderName: String,
    ): ArtCandidate? {
        val usable = candidates.filter { it.folderDepth > 0 && isCandidate(it.fileName) }
        val own = usable.filter { it.folderDepth == songFolderDepth }
        val useParent = isDiscFolder(songFolderName) || own.isEmpty()
        val parent = if (useParent) usable.filter { it.folderDepth == songFolderDepth - 1 } else emptyList()
        val scope = own + parent
        if (scope.isEmpty()) return null

        val named = scope.filter { namedRank(it.fileName) >= 0 }
        if (named.isNotEmpty()) {
            return named.minWith(
                compareBy<ArtCandidate>(
                    { namedRank(it.fileName) },
                    { if (it.folderDepth == songFolderDepth) 0 else 1 },
                    { IMAGE_EXTENSIONS.indexOf(ext(it.fileName)) },
                    { it.fileName.lowercase() },
                    { it.fileName },
                ),
            )
        }
        return scope.minWith(
            compareBy<ArtCandidate>(
                { if (it.folderDepth == songFolderDepth) 0 else 1 },
                { -it.area },
                { it.fileName.lowercase() },
                { it.fileName },
            ),
        )
    }

    /**
     * Legacy entry point (M1 `FolderScanner`): images of the song folder only, no dimensions,
     * folder depth unknown. Applies the current rules (user > embedded > named > other, webp,
     * exclusions) with every image treated as a song-folder candidate. Prefer the overload taking
     * [ArtCandidate]s, which adds the parent scope, the root rule and pixel area (BN-436).
     */
    fun resolve(
        audioDocUri: String,
        hasEmbeddedArt: Boolean,
        folderImages: List<FolderImage>,
        userAssigned: String? = null,
    ): String = resolve(
        audioDocUri = audioDocUri,
        hasEmbeddedArt = hasEmbeddedArt,
        candidates = folderImages.map { ArtCandidate(it.fileName, it.docUri, folderDepth = 1) },
        songFolderDepth = 1,
        songFolderName = "",
        userAssigned = userAssigned,
    )

    private fun ext(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()

    private fun namedRank(fileName: String): Int =
        NAMED_STEMS.indexOf(fileName.substringAfterLast('/').substringBeforeLast('.').lowercase())
}
