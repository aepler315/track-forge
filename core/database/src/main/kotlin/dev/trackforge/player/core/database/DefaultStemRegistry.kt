package dev.trackforge.player.core.database

import dev.trackforge.player.core.model.StemRegistryEntry

/**
 * Pre-seeded canonical stems (§10): the htdemucs_6s set plus common extras. All rows are
 * user-editable/deletable after seeding. Public (not internal) so core:data's FolderScanner can
 * seed on demand too — the Room onCreate callback seeds fire-and-forget, so a scan that runs
 * before it lands would otherwise see an empty registry and skip canonical-name resolution.
 */
object DefaultStemRegistry {

    fun seed(): List<StemRegistryEntry> = listOf(
        entry("Vocals", "mic", 0xFFE91E63.toInt(), 0, listOf("Vox")),
        entry("Drums", "drum", 0xFFFF5722.toInt(), 1, listOf("Drum")),
        entry("Bass", "bass", 0xFF3F51B5.toInt(), 2),
        entry("Guitar", "guitar", 0xFF4CAF50.toInt(), 3, listOf("Gtr")),
        entry("Piano", "piano", 0xFF9C27B0.toInt(), 4),
        entry("Other", "other", 0xFF607D8B.toInt(), 5),
        entry("Keys", "keys", 0xFF00BCD4.toInt(), 6),
        entry("Synth", "synth", 0xFFFFC107.toInt(), 7),
        entry("Strings", "strings", 0xFF795548.toInt(), 8),
        entry("Brass", "brass", 0xFFFF9800.toInt(), 9),
        entry("FX", "fx", 0xFF8BC34A.toInt(), 10),
    )

    private fun entry(
        name: String,
        iconKey: String,
        colorArgb: Int,
        sortOrder: Int,
        aliases: List<String> = emptyList(),
    ) = StemRegistryEntry(canonicalName = name, iconKey = iconKey, colorArgb = colorArgb, sortOrder = sortOrder, aliases = aliases)
}
