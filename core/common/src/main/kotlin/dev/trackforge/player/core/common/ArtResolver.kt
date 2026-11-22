package dev.trackforge.player.core.common

/**
 * §15 album art. `songs.artSource` stores one of:
 * - `null` — not resolved yet (pre-pipeline rows)
 * - [NONE] — resolved, nothing in the precedence chain
 * - `embedded:<audioDocUri>` — embedded picture in the audio file
 * - a folder image document URI (named or other folder image, [R15-18])
 * - `user:<docUri>` — user-assigned, highest priority [R15-16]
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

/**
 * A folder image candidate. [width] and [height] come from the image header only [R15-18]; they
 * are optional because the named tier does not need them. Unknown counts as area 0.
 */
data class FolderImage(
    val fileName: String,
    val docUri: String,
    val width: Int? = null,
    val height: Int? = null,
) {
    val area: Long get() = (width ?: 0).toLong() * (height ?: 0).toLong()
}

/**
 * §15 album art selection.
 *
 * Precedence [R15-16] (re-ratified v1.1, decision #24): user-assigned > embedded > named folder
 * image > other folder image.
 *
 * Folder selection [R15-18], [RA-07]:
 * - Candidates are jpg/jpeg/png/webp, case-insensitive. Dotfiles (AppleDouble `._*` too) are out,
 *   and so are stems matching `back|cd|disc|inlay|tray|booklet|matrix|AlbumArtSmall|AlbumArt_.*_Small`.
 * - Named tier: stem in the order cover, folder, front, albumart, album; ties by that order,
 *   then extension order (jpg, jpeg, png, webp), then name.
 * - Other tier: largest pixel area, ties by name.
 * - Scope: the song's folder first. The parent is searched only when the song folder is a disc
 *   folder [RA-05] or holds no candidates. Images in a library root folder are never used.
 *
 * For a disc folder both folders are in scope, and the order is named-in-disc, named-in-parent,
 * other-in-disc, other-in-parent: the album's `cover.jpg` beats a booklet scan that happens to
 * sit next to the disc's tracks (BN-433).
 */
object ArtResolver {

    private val IMAGE_EXT = listOf("jpg", "jpeg", "png", "webp")
    private val NAMED_STEMS = listOf("cover", "folder", "front", "albumart", "album")
    private val EXCLUDED_STEM =
        Regex("back|cd|disc|inlay|tray|booklet|matrix|albumartsmall|albumart_.*_small", RegexOption.IGNORE_CASE)
    private val DISC_FOLDER = Regex("^(cd|disc|disk)\\s*\\d+$")

    /** True for any jpg/jpeg/png/webp name. Use [isCandidate] to apply the exclusions too. */
    fun isImageFile(fileName: String): Boolean = extension(fileName) in IMAGE_EXT

    /** [RA-07] art candidate: an image extension, not a dotfile, not an excluded stem. */
    fun isCandidate(fileName: String): Boolean {
        if (fileName.startsWith(".")) return false
        if (!isImageFile(fileName)) return false
        return !EXCLUDED_STEM.matches(stem(fileName))
    }

    /** [RA-05] disc folder name: `^(cd|disc|disk)\s*\d+$`, casefolded. */
    fun isDiscFolder(folderName: String): Boolean = DISC_FOLDER.matches(folderName.trim().lowercase())

    /**
     * Picks the folder image for a song [R15-18].
     *
     * @param folderImages images in the song's own folder.
     * @param parentImages images in its parent folder; empty when there is no parent.
     * @param folderName the song folder's own name (last path segment), for the disc test.
     * @param folderIsRoot the song sits directly in a library root: nothing in it is used.
     * @param parentIsRoot the parent is a library root: nothing in it is used.
     */
    fun pickFolderImage(
        folderImages: List<FolderImage>,
        parentImages: List<FolderImage> = emptyList(),
        folderName: String = "",
        folderIsRoot: Boolean = false,
        parentIsRoot: Boolean = false,
    ): FolderImage? {
        val own = if (folderIsRoot) emptyList() else folderImages.filter { isCandidate(it.fileName) }
        // A song directly in a root has no parent inside the library.
        val parentInScope = !folderIsRoot && !parentIsRoot && (own.isEmpty() || isDiscFolder(folderName))
        val parent = if (parentInScope) parentImages.filter { isCandidate(it.fileName) } else emptyList()
        return named(own) ?: named(parent) ?: other(own) ?: other(parent)
    }

    fun resolve(
        audioDocUri: String,
        hasEmbeddedArt: Boolean,
        folderImages: List<FolderImage>,
        userAssigned: String? = null,
        parentImages: List<FolderImage> = emptyList(),
        folderName: String = "",
        folderIsRoot: Boolean = false,
        parentIsRoot: Boolean = false,
    ): String {
        ArtSource.userAssigned(userAssigned)?.let { return it }
        if (hasEmbeddedArt) return ArtSource.embedded(audioDocUri)
        pickFolderImage(folderImages, parentImages, folderName, folderIsRoot, parentIsRoot)?.let { return it.docUri }
        return ArtSource.NONE
    }

    private fun named(images: List<FolderImage>): FolderImage? =
        images.filter { stem(it.fileName).lowercase() in NAMED_STEMS }
            .minWithOrNull(
                compareBy<FolderImage>(
                    { NAMED_STEMS.indexOf(stem(it.fileName).lowercase()) },
                    { IMAGE_EXT.indexOf(extension(it.fileName)) },
                    { it.fileName.lowercase() },
                    { it.fileName },
                ),
            )

    private fun other(images: List<FolderImage>): FolderImage? =
        images.minWithOrNull(
            compareByDescending<FolderImage> { it.area }.thenBy { it.fileName.lowercase() }.thenBy { it.fileName },
        )

    private fun extension(fileName: String): String =
        fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()

    private fun stem(fileName: String): String = fileName.substringBeforeLast('.')
}
