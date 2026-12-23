package dev.trackforge.player.app.nav

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navigation
import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.testing.RegisterComponentActivityRule
import dev.trackforge.player.core.ui.AdaptiveListDetail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The §18.0b [R18.0b-04] Back order through the real dispatcher: the shell's [ShellNavigator] and
 * [ShellBackHandler], a NavHost shaped like the app's (a nested Library graph whose start is the
 * first view), and a list-detail screen with its own BackHandler, as the browse screens have.
 *
 * Overlay (Queue) → detail pane → non-start Library view or destination → Library's first view →
 * exit (no enabled callback left, so the system finishes the activity).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ShellBackNavigationTest {

    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(compose)

    private lateinit var navController: NavHostController
    private val route: String? get() = navController.currentBackStackEntry?.destination?.route

    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun setShell() {
        compose.setContent {
            navController = rememberNavController()
            val navigator = remember(navController) { ShellNavigator(navController) }
            val entry by navController.currentBackStackEntryAsState()
            ShellBackHandler(entry?.destination?.route, libraryFirstView = "artists") { navigator.backToFirstView("artists") }
            NavHost(navController, startDestination = "library") {
                navigation(startDestination = "artists", route = "library") {
                    composable("artists") { Text("Artists list") }
                    composable("albums") { FakeListDetail() }
                }
                composable("folders") { Text("Folders list") }
                composable("queue") { Text("Queue screen") }
            }
            // Expose the navigator to the test through the composition.
            testNavigator = navigator
        }
        compose.waitForIdle()
    }

    private var testNavigator: ShellNavigator? = null

    @Test
    fun backWalksOverlayThenDetailThenFirstViewThenExits() {
        setShell()
        val nav = checkNotNull(testNavigator)
        compose.runOnIdle { nav.go("albums") }
        compose.onNodeWithText("Album A").performClick()
        compose.onNodeWithText("Album A tracks").assertExists()
        compose.runOnIdle { nav.open("queue") }
        compose.waitForIdle()
        assertThat(route).isEqualTo("queue")

        back() // Queue screen → browse context
        assertThat(route).isEqualTo("albums")
        compose.onNodeWithText("Album A tracks").assertExists()

        back() // detail pane → its list
        assertThat(route).isEqualTo("albums")
        compose.onNodeWithText("Album A tracks").assertDoesNotExist()

        back() // non-start Library view → Library's first view
        assertThat(route).isEqualTo("artists")

        compose.runOnIdle { nav.go("folders") }
        compose.waitForIdle()
        back() // non-start destination → Library's first view
        assertThat(route).isEqualTo("artists")

        // Library's first view: nothing claims Back, so the system exits.
        compose.runOnIdle { assertThat(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks()).isFalse() }
    }

    @Test
    fun shellHandlerCoversADestinationRestoredAsTheOnlyEntry() {
        setShell()
        // Folders as the only back-stack entry (e.g. restored without Library beneath it).
        compose.runOnIdle {
            navController.navigate("folders") { popUpTo(navController.graph.id) { inclusive = true } }
        }
        compose.waitForIdle()
        assertThat(route).isEqualTo("folders")
        back()
        assertThat(route).isEqualTo("artists")
        // Folders is gone from the stack: the next Back exits.
        compose.runOnIdle { assertThat(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks()).isFalse() }
    }
}

/** A list-detail screen whose selection is rememberSaveable and whose Back closes the detail. */
@Composable
private fun FakeListDetail() {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = selected != null) { selected = null }
    AdaptiveListDetail(
        selection = selected,
        list = { Column { Text("Album A", Modifier.clickable { selected = "Album A" }) } },
        detail = { Text("$it tracks") },
    )
}
