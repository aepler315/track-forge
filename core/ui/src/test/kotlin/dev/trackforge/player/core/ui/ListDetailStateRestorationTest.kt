package dev.trackforge.player.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.testing.RegisterComponentActivityRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * §18.0a [R18.0a-04]: the list-detail selection survives recreation (StateRestorationTester saves
 * and restores the composition as an activity recreation does), and the same selection drives one
 * pane on compact widths and two panes on medium ones (§18.0a [R18.0a-02]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h800dp")
class ListDetailStateRestorationTest {

    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(compose)

    @Composable
    private fun Screen(width: Dp) {
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        Column(Modifier.requiredWidth(width)) {
            AdaptiveListDetail(
                selection = selected,
                list = {
                    Column {
                        listOf("Alpha", "Beta").forEach { name ->
                            Text("Row $name", Modifier.clickable { selected = name })
                        }
                    }
                },
                detail = { Text("Detail $it") },
                emptyDetail = { Text("Nothing selected") },
            )
        }
    }

    @Test
    fun recreationKeepsTheSelectedDetail_twoPane() {
        val tester = StateRestorationTester(compose)
        tester.setContent { Screen(width = 800.dp) }
        // Two panes: the list and the empty-detail hint side by side.
        compose.onNodeWithText("Row Alpha").assertExists()
        compose.onNodeWithText("Nothing selected").assertExists()
        compose.onNodeWithText("Row Beta").performClick()
        compose.onNodeWithText("Detail Beta").assertExists()
        compose.onNodeWithText("Row Alpha").assertExists()

        tester.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Detail Beta").assertExists()
        compose.onNodeWithText("Row Alpha").assertExists()
    }

    @Test
    fun recreationKeepsTheSelectedDetail_onePane() {
        val tester = StateRestorationTester(compose)
        tester.setContent { Screen(width = 400.dp) }
        compose.onNodeWithText("Nothing selected").assertDoesNotExist()
        compose.onNodeWithText("Row Alpha").performClick()
        // One pane: the detail replaces the list.
        compose.onNodeWithText("Detail Alpha").assertExists()
        compose.onNodeWithText("Row Beta").assertDoesNotExist()

        tester.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Detail Alpha").assertExists()
        compose.onNodeWithText("Row Beta").assertDoesNotExist()
    }
}
