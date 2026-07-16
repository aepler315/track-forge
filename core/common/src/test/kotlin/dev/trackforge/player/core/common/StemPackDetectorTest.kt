package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class StemPackDetectorTest {

    private val known = setOf(
        "drums", "bass", "guitar", "vocals", "piano", "other",
        "Drums", "Bass", "Guitar", "Vocals", "Piano", "Other",
    )

    @Test
    fun `preferred bare stem pack is detected`() {
        assertThat(
            StemPackDetector.isStemPackDirectory(
                listOf("drums", "guitar", "bass", "vocals", "piano"),
                known,
            ),
        ).isTrue()
    }

    @Test
    fun `legacy parenthetical pack is detected`() {
        assertThat(
            StemPackDetector.isStemPackDirectory(
                listOf(
                    "04 Bat Country (Bass)",
                    "04 Bat Country (Drums)",
                    "04 Bat Country (Guitar)",
                    "04 Bat Country (Vocals)",
                ),
                known,
            ),
        ).isTrue()
    }

    @Test
    fun `normal album track list is not a stem pack`() {
        assertThat(
            StemPackDetector.isStemPackDirectory(
                listOf("01 Intro", "02 Verse", "03 Chorus", "04 Outro"),
                known,
            ),
        ).isFalse()
    }

    @Test
    fun `single stem file alone is not a pack`() {
        assertThat(
            StemPackDetector.isStemPackDirectory(listOf("drums"), known),
        ).isFalse()
    }
}
