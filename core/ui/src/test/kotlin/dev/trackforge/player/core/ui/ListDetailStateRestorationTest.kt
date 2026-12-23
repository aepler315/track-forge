package dev.trackforge.player.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import kotlinx.coroutines.runBlocking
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

    @Test
    fun onePane_backKeepsTheListScrollPosition() {
        var selected by mutableStateOf<Int?>(null)
        val listState = mutableListOf<LazyListState>()
        compose.setContent {
            Column(Modifier.requiredWidth(400.dp)) {
                AdaptiveListDetail(
                    selection = selected,
                    list = {
                        val state = rememberLazyListState()
                        SideEffect { listState += state }
                        LazyColumn(state = state) { items(200) { Text("Row $it") } }
                    },
                    detail = { Text("Detail $it") },
                )
            }
        }
        compose.runOnIdle { runBlocking { listState.last().scrollToItem(100) } }
        compose.runOnIdle { selected = 100 }
        compose.onNodeWithText("Row 100").assertDoesNotExist()
        compose.runOnIdle { selected = null }
        compose.onNodeWithText("Row 100").assertExists()
    }

    @Test
    fun onePane_closingNeverShowsTheEmptyHint() {
        var selected by mutableStateOf<String?>("Alpha")
        compose.setContent {
            Column(Modifier.requiredWidth(400.dp)) {
                AdaptiveListDetail(
                    selection = selected,
                    list = { Text("List") },
                    detail = { Text("Detail $it") },
                    emptyDetail = { Text("Nothing selected") },
                )
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { selected = null }
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Nothing selected").assertDoesNotExist()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Detail Alpha").assertDoesNotExist()
    }
}
