package dev.trackforge.player.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Global stem profile (§4/§10). Rules are keyed by canonical stem name.
 * Absent stems on a given song are ignored. One seeded profile: "Drumless".
 */
@Entity(tableName = "stem_profiles")
data class StemProfile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** JSON: canonicalName → [StemMixRule] (gainDb / mute; solo is session-only). */
    val rules: String,
    /** Ratified: IGNORE — rules for stems the song does not have are skipped. */
    val absentBehavior: String = ABSENT_IGNORE,
    val builtIn: Boolean = false,
) {
    fun decodedRules(): Map<String, StemMixRule> = rulesFromJson(rules)

    companion object {
        const val ABSENT_IGNORE = "IGNORE"

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun rulesFromJson(raw: String): Map<String, StemMixRule> = try {
            json.decodeFromString(raw)
        } catch (_: Exception) {
            emptyMap()
        }

        fun rulesToJson(rules: Map<String, StemMixRule>): String =
            json.encodeToString(rules)
    }
}
