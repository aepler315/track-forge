package dev.trackforge.player.core.database

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The on-device copies of the migration and open-guard tests (D1, BN-102) must stay in step with
 * the Robolectric originals (§4.1 [R4.1-02], [R4.1-05]). Only the Emulator stage runs the device
 * copies, so drift is otherwise found late: schema v12 (BN-261) updated the host tests but left
 * the device copy asserting version 11, and its v11 → v12 case was never copied (BN-280).
 */
class DeviceTestParityTest {

    private val hostDir = File("src/test/kotlin/dev/trackforge/player/core/database")
    private val deviceDir = File("src/androidTest/kotlin/dev/trackforge/player/core/database")

    private fun testCount(file: File): Int {
        assertThat(file.isFile).isTrue()
        return Regex("""^\s*@Test\b""", RegexOption.MULTILINE).findAll(file.readText()).count()
    }

    @Test
    fun `every host migration case has a device copy`() {
        assertThat(testCount(File(deviceDir, "AppMigrationsDeviceTest.kt")))
            .isEqualTo(testCount(File(hostDir, "AppMigrationsRoomTest.kt")))
        assertThat(testCount(File(deviceDir, "DatabaseOpenGuardDeviceTest.kt")))
            .isEqualTo(testCount(File(hostDir, "DatabaseOpenGuardTest.kt")))
    }

    @Test
    fun `device copies name the current schema version through AppDatabase VERSION`() {
        // A literal current version goes stale at the next bump, as "isEqualTo(11)" did at v12.
        val current = AppDatabase.VERSION
        val stale = listOf("AppMigrationsDeviceTest.kt", "DatabaseOpenGuardDeviceTest.kt").flatMap { name ->
            File(deviceDir, name).readLines().withIndex()
                .filter { (_, line) ->
                    line.contains(".version).isEqualTo($current)") || line.contains("-to-v$current\"")
                }
                .map { (i, line) -> "$name:${i + 1}: ${line.trim()}" }
        }
        assertThat(stale).isEmpty()
    }
}
