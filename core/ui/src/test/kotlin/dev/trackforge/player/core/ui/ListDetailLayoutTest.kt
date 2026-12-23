package dev.trackforge.player.core.ui

import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Sizing rules of the §18.0a [R18.0a-02] list-detail. */
class ListDetailLayoutTest {

    @Test
    fun `a medium window minus the rail is the two-pane threshold`() {
        assertThat(ListDetailLayout.partitionsFor(519.dp)).isEqualTo(1)
        assertThat(ListDetailLayout.partitionsFor(520.dp)).isEqualTo(2)
        // Medium 600 dp window minus an 80 dp rail.
        assertThat(ListDetailLayout.partitionsFor((600 - 80).dp)).isEqualTo(2)
        // Compact phone.
        assertThat(ListDetailLayout.partitionsFor(411.dp)).isEqualTo(1)
    }

    @Test
    fun `the list pane takes 40 percent between 240 and 360 dp`() {
        assertThat(ListDetailLayout.listPaneWidth(520.dp)).isEqualTo(240.dp)
        assertThat(ListDetailLayout.listPaneWidth(800.dp)).isEqualTo(320.dp)
        assertThat(ListDetailLayout.listPaneWidth(1200.dp)).isEqualTo(360.dp)
    }
}
