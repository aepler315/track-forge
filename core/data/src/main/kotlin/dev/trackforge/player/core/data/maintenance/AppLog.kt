package dev.trackforge.player.core.data.maintenance

import dev.trackforge.player.core.data.playback.ApplicationScope
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §19.15 Logging + Export logs (BN-266): while `advanced.logging` is on, app log lines go into a
 * bounded in-memory buffer, redacted as they are recorded ([LogRedaction]); off clears it. Nothing
 * is written to disk until the user exports, which shares a cache file through the app's
 * FileProvider with a temporary read grant.
 */
@Singleton
class AppLogController @Inject constructor(
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val tree = BufferTree(CAPACITY)
    private var planted = false
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            settings.observeValue(SettingsKeys.LOGGING)
                .map { it == "true" }
                .distinctUntilChanged()
                .collect(::setEnabled)
        }
    }

    @Synchronized
    internal fun setEnabled(on: Boolean) {
        if (on && !planted) {
            Timber.plant(tree)
            planted = true
        } else if (!on && planted) {
            Timber.uproot(tree)
            planted = false
            tree.clear()
        }
    }

    val enabled: Boolean @Synchronized get() = planted

    /** The export file's text: a header, then the buffered (already redacted) lines. */
    fun exportText(appVersion: String): String = buildString {
        append("TrackForge log export\n")
        append("Version: ").append(appVersion).append('\n')
        append("Exported: ").append(timestamp(System.currentTimeMillis())).append('\n')
        append("Secrets are redacted; file paths and content URIs are hashed.\n\n")
        val lines = tree.snapshot()
        if (lines.isEmpty()) append("(no log lines recorded — turn Logging on and reproduce the problem)\n")
        lines.forEach { append(it).append('\n') }
    }

    internal fun snapshot(): List<String> = tree.snapshot()

    private class BufferTree(private val capacity: Int) : Timber.Tree() {
        private val lines = ArrayDeque<String>(capacity)

        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            val level = when (priority) {
                android.util.Log.VERBOSE -> 'V'
                android.util.Log.DEBUG -> 'D'
                android.util.Log.INFO -> 'I'
                android.util.Log.WARN -> 'W'
                android.util.Log.ERROR -> 'E'
                else -> 'A'
            }
            val body = if (t != null) "$message | ${t.javaClass.simpleName}: ${t.message}" else message
            val line = "${timestamp(System.currentTimeMillis())} $level/${tag ?: "-"}: ${LogRedaction.redact(body)}"
            synchronized(lines) {
                if (lines.size == capacity) lines.removeFirst()
                lines.addLast(line)
            }
        }

        fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

        fun clear() = synchronized(lines) { lines.clear() }
    }

    companion object {
        const val CAPACITY = 2_000

        private fun timestamp(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(ms))
    }
}

/**
 * §19.15 "secrets redacted; PRIVATE paths/titles hashed" (BN-266). Every content/file URI and
 * absolute storage path is replaced by a short stable hash, which covers private-folder paths
 * without needing to know which folders are private; `key=`/`token=`-style values are blanked.
 * Song titles are not logged by the app's own log calls.
 */
object LogRedaction {
    private val uri = Regex("""\b(?:content|file)://\S+""")
    private val path = Regex("""(?<![\w:/])/(?:storage|sdcard|data|mnt)/\S+""")
    private val secret = Regex("""(?i)\b(api[_-]?key|token|secret|password|session[_-]?key|authorization)(\s*[=:]\s*)("[^"]*"|\S+)""")

    fun redact(line: String): String {
        var out = secret.replace(line) { m -> m.groupValues[1] + m.groupValues[2] + "***" }
        out = uri.replace(out) { m -> "<uri:${hash(m.value)}>" }
        out = path.replace(out) { m -> "<path:${hash(m.value)}>" }
        return out
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).take(4).joinToString("") { "%02x".format(it) }
}
