package dev.trackforge.player.core.data.scan

/**
 * §5 tag-mask fallback: substitute values for tag fields a folder's mask disables, derived from
 * the file name and folder path rather than the (deliberately distrusted) embedded tag. Fields
 * with no reasonable path-derived substitute (genre, composer, comment) simply resolve to null —
 * masking them means "don't trust this tag", not "invent a value".
 */
internal object TagMaskDerivation {

    private val LEADING_TRACK_NUMBER = Regex("""^(\d{1,3})[\s.\-_]+""")
    private val YEAR_TOKEN = Regex("""(?<!\d)((?:19|20)\d{2})(?!\d)""")
    private val DISC_TOKEN = Regex("""(?i)\b(?:cd|disc|disk)\s*0*(\d{1,2})\b""")

    /** e.g. "04 Bat Country" -> "Bat Country"; unchanged when there's no leading track number. */
    fun deriveTitle(fileNameStem: String): String =
        fileNameStem.replace(LEADING_TRACK_NUMBER, "").trim().ifEmpty { fileNameStem }

    fun deriveTrackNo(fileNameStem: String): Int? =
        LEADING_TRACK_NUMBER.find(fileNameStem)?.groupValues?.get(1)?.toIntOrNull()

    /** The folder two levels above the file (Artist/Album/file) — null under a flatter tree. */
    fun deriveArtist(folderSegments: List<String>): String? = folderSegments.getOrNull(folderSegments.size - 2)

    /** The file's immediate containing folder (Artist/Album/file). */
    fun deriveAlbum(folderSegments: List<String>): String? = folderSegments.lastOrNull()

    /** First 19xx/20xx token found in a folder segment (e.g. "City Of Evil (2005)"), closest segment first. */
    fun deriveYear(folderSegments: List<String>): Int? =
        folderSegments.asReversed().firstNotNullOfOrNull { segment -> YEAR_TOKEN.find(segment)?.groupValues?.get(1)?.toIntOrNull() }

    /** First "CD2"/"Disc 2"/"Disk 02"-style token found in a folder segment, closest segment first. */
    fun deriveDiscNo(folderSegments: List<String>): Int? =
        folderSegments.asReversed().firstNotNullOfOrNull { segment -> DISC_TOKEN.find(segment)?.groupValues?.get(1)?.toIntOrNull() }
}
