package dev.trackforge.player.core.common

/**
 * Heuristic: a directory of audio files is a **stem pack** (not a song list) when
 * almost every file names a known stem role (`drums`, `bass`, `04 Song (Vocals)`, …).
 *
 * Used when scanning MAIN roots so nested `Artist/Album/Song/drums.flac` packs never
 * become library songs even if the user only registered one music tree.
 */
object StemPackDetector {

    /**
     * [fileNamesWithoutExtension] are bare stems of audio files **directly** in one folder
     * (not recursive). [knownStemNames] are canonical names + aliases, case-insensitive.
     */
    fun isStemPackDirectory(
        fileNamesWithoutExtension: List<String>,
        knownStemNames: Set<String>,
    ): Boolean {
        if (fileNamesWithoutExtension.size < 2) return false
        val known = knownStemNames.map { it.lowercase() }.toSet()
        if (known.isEmpty()) return false

        var stemLike = 0
        for (raw in fileNamesWithoutExtension) {
            val name = VariantMatching.resolveStemRawName(raw).lowercase()
            if (name in known) {
                stemLike++
                continue
            }
            // Legacy: "04 Bat Country (Bass)" already resolved by resolveStemRawName.
            // Also treat pure registry names with track prefixes stripped.
            val stripped = name.replace(Regex("""^\d{1,3}[\s.\-_]+"""), "").trim()
            if (stripped in known) stemLike++
        }
        // ≥60% of files name a known stem role (e.g. 5/6 or 2/2).
        return stemLike >= 2 &&
            stemLike.toDouble() / fileNamesWithoutExtension.size >= 0.6
    }

    fun namesFromRegistry(
        canonicalAndAliases: List<Pair<String, List<String>>>,
    ): Set<String> = buildSet {
        for ((canonical, aliases) in canonicalAndAliases) {
            add(canonical)
            addAll(aliases)
        }
    }
}
