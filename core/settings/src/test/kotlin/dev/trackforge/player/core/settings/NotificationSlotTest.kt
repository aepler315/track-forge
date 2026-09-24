package dev.trackforge.player.core.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class NotificationSlotTest {

    @Test
    fun `blank uses the given default`() {
        assertThat(NotificationSlot.parse("", NotificationSlot.FAVORITE)).isEqualTo(NotificationSlot.FAVORITE)
        assertThat(NotificationSlot.parse("  ", NotificationSlot.JUMP_BACK)).isEqualTo(NotificationSlot.JUMP_BACK)
    }

    @Test
    fun `unknown values fall back to the default`() {
        assertThat(NotificationSlot.parse("nope", NotificationSlot.NONE)).isEqualTo(NotificationSlot.NONE)
        assertThat(NotificationSlot.parse("jump_back", NotificationSlot.NONE)).isEqualTo(NotificationSlot.JUMP_BACK)
    }

    @Test
    fun `actions drop none and keep order`() {
        assertThat(NotificationSlot.actions("jump_back", "favorite"))
            .containsExactly(NotificationSlot.JUMP_BACK, NotificationSlot.FAVORITE)
            .inOrder()
        assertThat(NotificationSlot.actions("none", "variant_cycle"))
            .containsExactly(NotificationSlot.VARIANT_CYCLE)
        assertThat(NotificationSlot.actions("none", "none")).isEmpty()
    }
}
