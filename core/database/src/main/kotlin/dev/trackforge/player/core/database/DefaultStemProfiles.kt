package dev.trackforge.player.core.database

import dev.trackforge.player.core.model.StemMixRule
import dev.trackforge.player.core.model.StemProfile

/** Pre-seeded global stem profiles (§10 / §19.2). Drumless mutes canonical Drums. */
object DefaultStemProfiles {

    const val DRUMLESS_NAME = "Drumless"

    fun seed(): List<StemProfile> = listOf(
        StemProfile(
            name = DRUMLESS_NAME,
            rules = StemProfile.rulesToJson(mapOf("Drums" to StemMixRule(mute = true))),
            absentBehavior = StemProfile.ABSENT_IGNORE,
            builtIn = true,
        ),
    )
}
