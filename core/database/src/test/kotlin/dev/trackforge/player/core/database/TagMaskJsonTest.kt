package dev.trackforge.player.core.database

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.model.PlayEndReason
import dev.trackforge.player.core.model.PlayEvent
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.TagMaskJson
import org.junit.jupiter.api.Test

/** §4 `folder_rules.tagMask` codec and the §4.1 [R4.1-08] legacy play_events read rules. */
class TagMaskJsonTest {

    @Test
    fun `empty mask is null and round-trips disabled fields`() {
        assertThat(TagMaskJson.encode(emptySet())).isNull()
        val json = TagMaskJson.encode(setOf(TagMaskField.YEAR, TagMaskField.GENRE))!!
        // Only disabled fields are written, in enum order (stable across runs).
        assertThat(json).isEqualTo(TagMaskJson.encode(setOf(TagMaskField.GENRE, TagMaskField.YEAR)))
        assertThat(json).doesNotContain("true")
        assertThat(TagMaskJson.decode(json)).containsExactly(TagMaskField.GENRE, TagMaskField.YEAR)
    }

    @Test
    fun `enabled, unknown and malformed entries are ignored`() {
        assertThat(TagMaskJson.decode("""{"GENRE":true,"FUTURE":false,"YEAR":false}""")).containsExactly(TagMaskField.YEAR)
        assertThat(TagMaskJson.decode("not json")).isEmpty()
        assertThat(TagMaskJson.decode(null)).isEmpty()
    }

    @Test
    fun `legacy play events derive source time and end reason`() {
        val legacySkip = PlayEvent(songId = 1, startedAt = 0, msListened = 900, completed = false, skippedAtMs = 400)
        assertThat(legacySkip.effectiveMsListenedSource).isEqualTo(900)
        assertThat(legacySkip.effectiveEndReason).isEqualTo(PlayEndReason.SKIP)
        val legacyNatural = PlayEvent(songId = 1, startedAt = 0, msListened = 900, completed = true)
        assertThat(legacyNatural.effectiveEndReason).isEqualTo(PlayEndReason.NATURAL)
        val current = legacyNatural.copy(endReason = PlayEndReason.STOP, msListenedSource = 1_200)
        assertThat(current.effectiveEndReason).isEqualTo(PlayEndReason.STOP)
        assertThat(current.effectiveMsListenedSource).isEqualTo(1_200)
        assertThat(PlayEvent(songId = 1, startedAt = 0, msListened = 0, completed = false).eventUuid)
            .isNotEqualTo(PlayEvent(songId = 1, startedAt = 0, msListened = 0, completed = false).eventUuid)
    }
}
