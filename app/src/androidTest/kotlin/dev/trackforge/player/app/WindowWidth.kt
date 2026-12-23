package dev.trackforge.player.app

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Resizes the window as a fold/unfold or desktop resize does, on any emulator: overriding the
 * display density changes the width in dp, which is what the shell's size classes key on
 * (§18.0a [R18.0a-02], [R18.0a-05]). Always [reset] afterwards; the override outlives the test.
 */
internal object WindowWidth {
    fun set(widthDp: Int) {
        val px = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.widthPixels
        shell("wm density ${px * 160 / widthDp}")
    }

    fun reset() = shell("wm density reset")

    private fun shell(command: String) {
        val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        // Reading to the end waits for the command to finish.
        ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
    }
}
