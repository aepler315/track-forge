package dev.trackforge.player.engine.audio

/**
 * Scan-time tag reader over libtrackforge_tags.so → libtag.so (TagLib 2, LGPL, §2/§5/§15).
 *
 * Loaded lazily on first use, never at class init, so JVM/Robolectric tests and devices without
 * the prebuilts keep working: [isAvailable] is false and callers fall back (MediaMetadataRetriever).
 */
object NativeTagReader {

    @Volatile
    private var loadState: Boolean? = null

    /** True once libtag.so and libtrackforge_tags.so are loaded; tries the load at most once. */
    val isAvailable: Boolean
        get() = loadState ?: synchronized(this) {
            loadState ?: tryLoad().also { loadState = it }
        }

    private fun tryLoad(): Boolean = try {
        // DT_NEEDED order: c++_shared (engine STL) → tag → trackforge_tags.
        System.loadLibrary("tag")
        System.loadLibrary("trackforge_tags")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    /**
     * Reads every tag of the file behind [fd] (borrowed: not closed, file offset untouched).
     * [displayName] (e.g. `song.flac`) picks the format by extension before content sniffing.
     *
     * Returns flat key/value pairs (`[k0, v0, k1, v1, …]`): upper-cased TagLib PropertyMap keys,
     * one pair per value in tag order, plus `@`-prefixed synthetic keys — see [TagKeys]. Null
     * when the library is unavailable or TagLib cannot parse the file.
     */
    fun read(fd: Int, displayName: String): Array<String>? {
        if (!isAvailable) return null
        return try {
            nativeReadTags(fd, displayName)
        } catch (_: UnsatisfiedLinkError) {
            null
        }
    }

    private external fun nativeReadTags(fd: Int, displayName: String): Array<String>?

    /** Synthetic keys emitted next to the PropertyMap entries. */
    object TagKeys {
        const val CODEC = "@CODEC"
        const val BITS_PER_SAMPLE = "@BITS_PER_SAMPLE"
        const val SAMPLE_RATE = "@SAMPLE_RATE"
        const val CHANNELS = "@CHANNELS"
        const val DURATION_MS = "@DURATION_MS"
        const val BITRATE_KBPS = "@BITRATE_KBPS"
        /** §15 R15-25 POPM already selected and mapped to 0–10. */
        const val POPM_RATING = "@POPM_RATING"
        const val HAS_PICTURE = "@HAS_PICTURE"
        const val TAG_TYPES = "@TAG_TYPES"
        /** FLAC CUESHEET block audio track: `"<number>:<startMs>"`, one pair per track. */
        const val CUE_BLOCK_TRACK = "@CUE_BLOCK_TRACK"
    }
}
