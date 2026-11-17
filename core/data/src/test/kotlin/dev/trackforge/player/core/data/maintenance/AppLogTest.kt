package dev.trackforge.player.core.data.maintenance

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.MapSettings
import dev.trackforge.player.core.settings.SettingsKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import timber.log.Timber

/** §19.15 Logging + Export logs (BN-266): buffered only while on, redacted, cleared when off. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppLogTest {

    @AfterEach fun tearDown() = Timber.uprootAll()

    @Test
    fun `secrets are blanked and paths and uris hashed`() {
        val line = LogRedaction.redact(
            "open content://com.android.externalstorage.documents/tree/primary%3APrivate%2FA.flac " +
                "at /storage/emulated/0/Music/Private/A.flac token=abc123 apiKey: \"s3cr3t\"",
        )
        assertThat(line).doesNotContain("Private")
        assertThat(line).doesNotContain("abc123")
        assertThat(line).doesNotContain("s3cr3t")
        assertThat(line).contains("<uri:")
        assertThat(line).contains("<path:")
        assertThat(line).contains("token=***")
        // Stable: the same path always hashes the same, so a log can still be followed.
        assertThat(LogRedaction.redact("/storage/x/y.flac")).isEqualTo(LogRedaction.redact("/storage/x/y.flac"))
        assertThat(LogRedaction.redact("plain message")).isEqualTo("plain message")
    }

    @Test
    fun `lines are kept only while logging is on`() = runTest(UnconfinedTestDispatcher()) {
        val settings = MapSettings(mapOf(SettingsKeys.LOGGING to "false"))
        val log = AppLogController(settings, backgroundScope)
        log.start()
        runCurrent()
        Timber.i("before")
        assertThat(log.snapshot()).isEmpty()

        settings.setValue(SettingsKeys.LOGGING, "true")
        runCurrent()
        assertThat(log.enabled).isTrue()
        Timber.tag("Scan").w("root %s failed", "content://x/tree/secret")
        assertThat(log.snapshot()).hasSize(1)
        assertThat(log.snapshot().single()).contains("W/Scan: root <uri:")
        assertThat(log.exportText("1.0 (1)")).contains("root <uri:")

        settings.setValue(SettingsKeys.LOGGING, "false")
        runCurrent()
        assertThat(log.enabled).isFalse()
        assertThat(log.snapshot()).isEmpty()
        Timber.i("after")
        assertThat(log.snapshot()).isEmpty()
        assertThat(log.exportText("1.0 (1)")).contains("no log lines recorded")
    }

    @Test
    fun `the buffer is bounded`() {
        val log = AppLogController(MapSettings(emptyMap()), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        log.setEnabled(true)
        repeat(AppLogController.CAPACITY + 10) { Timber.d("line %d", it) }
        val lines = log.snapshot()
        assertThat(lines).hasSize(AppLogController.CAPACITY)
        assertThat(lines.last()).endsWith("line ${AppLogController.CAPACITY + 9}")
        log.setEnabled(false)
    }
}
