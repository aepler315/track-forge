package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SettingsGroupsTest {
    @Test
    fun `each registry section appears in exactly one task group`() {
        val sections = SettingsGroup.entries.flatMap { it.sections }
        assertThat(sections).containsNoDuplicates()
        assertThat(sections).containsExactlyElementsIn(SettingsSection.entries)
    }
}