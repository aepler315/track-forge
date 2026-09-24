package dev.trackforge.player.core.common

/**
 * §15 album art. `songs.artSource` stores one of:
 * - `null` — not resolved yet (pre-pipeline rows)
 * - [NONE] — resolved, nothing in the precedence chain
 * - `embedded:<audioDocUri>` — embedded picture in the audio file
 * - a folder image document URI (`cover.*` / `folder.*` / any jpg/png)
 * - `user:<docUri>` — user-assigned, lowest priority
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

data class FolderImage(
    val fileName: String,
    val docUri: String,
)

/**
 * §15 precedence: embedded > cover.* / folder.* (jpg/png) > any jpg/png in the folder > user-assigned.
 */
object ArtResolver {

    private val IMAGE_EXT = setOf("jpg", "jpeg", "png")

    fun isImageFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return ext in IMAGE_EXT
    }

    fun resolve(
        audioDocUri: String,
        hasEmbeddedArt: Boolean,
        folderImages: List<FolderImage>,
        userAssigned: String? = null,
    ): String {
        if (hasEmbeddedArt) return ArtSource.embedded(audioDocUri)
        namedCoverOrFolder(folderImages)?.let { return it.docUri }
        anyImage(folderImages)?.let { return it.docUri }
        ArtSource.userAssigned(userAssigned)?.let { return it }
        return ArtSource.NONE
    }

    private fun namedCoverOrFolder(images: List<FolderImage>): FolderImage? {
        val named = images.filter { image ->
            val stem = image.fileName.substringBeforeLast('.').lowercase()
            stem == "cover" || stem == "folder"
        }
        return named.minByOrNull { it.fileName.lowercase() }
    }

    private fun anyImage(images: List<FolderImage>): FolderImage? =
        images.minByOrNull { it.fileName.lowercase() }
}
