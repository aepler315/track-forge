package dev.trackforge.player.app

import android.os.StrictMode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/** §21.1 [R21.1-10] / BN-106: the debug app runs its main thread under a StrictMode disk policy. */
@RunWith(AndroidJUnit4::class)
class DebugStrictModeTest {

    @Test
    fun debugBuildInstallsAMainThreadDiskPolicy() {
        var policy = ""
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            policy = StrictMode.getThreadPolicy().toString()
        }
        // ThreadPolicy.toString() is "[StrictMode.ThreadPolicy; mask=N]"; LAX is mask=0.
        val mask = Regex("mask=(\\d+)").find(policy)?.groupValues?.get(1)?.toInt()
        assertThat(mask).isNotNull()
        assertThat(mask).isNotEqualTo(0)
    }
}
