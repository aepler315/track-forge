package dev.trackforge.player.app.nav

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Setup opens after a database read. Under a Compose test rule that effect resumes on the
 * database's thread; navigating there left a half-added entry that crashed the next activity
 * relaunch, and with it every emulator run after its first test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SetupRelaunchTest {

    class Host : ComponentActivity() {
        lateinit var nav: NavHostController

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContent {
                nav = rememberNavController()
                NavHost(nav, "library") {
                    composable("library") { Text("Library") }
                    composable(SETUP_ROUTE) { Text("Setup") }
                }
            }
        }
    }

    @Before
    fun registerHost() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, Host::class.java))
    }

    @Test
    fun setupOpenedFromAnotherThreadSurvivesARelaunch() {
        val main = shadowOf(Looper.getMainLooper())
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        main.idle()

        var failure: Throwable? = null
        val navigator = ShellNavigator(controller.get().nav)
        val worker = Thread {
            failure = runCatching { runBlocking(Dispatchers.Unconfined) { navigator.openWhenReady(SETUP_ROUTE) } }.exceptionOrNull()
        }.apply { start() }
        val deadline = System.nanoTime() + 10_000_000_000
        while (worker.isAlive && System.nanoTime() < deadline) {
            main.idle()
            worker.join(10)
        }
        assertThat(worker.isAlive).isFalse()
        assertThat(failure).isNull()

        controller.recreate()
        main.idle()
        assertThat(controller.get().nav.currentDestination?.route).isEqualTo(SETUP_ROUTE)
    }
}
