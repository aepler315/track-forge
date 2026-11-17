package dev.trackforge.player.core.data.net

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * §15 [R15-02] app identity for the provider User-Agent, defined once.
 *
 * [CONTACT] must be a project contact URL or mailbox, never a personal address and never a
 * placeholder. Until the owner supplies one, it is the project repository URL (BN-452, open).
 */
object AppIdentity {
    const val NAME = "TrackForge"
    const val CONTACT = "https://github.com/aepler315/track-forge"
}

/**
 * §15 [R15-02] / §21.3 [R21.3-38]: `App/Version (contact)`, e.g.
 * `TrackForge/0.1.0-m1 (https://…)`. MusicBrainz requires it; LRCLIB gets the same string.
 */
object UserAgent {
    /** The UA format MusicBrainz asks for: `Name/Version (contact)`. */
    val FORMAT = Regex("""^[A-Za-z][A-Za-z0-9]*/[A-Za-z0-9._+-]+ \([^()\s][^()]*\)$""")

    fun format(versionName: String?, contact: String = AppIdentity.CONTACT): String {
        // A version token has no spaces, slashes or parentheses; "-debug" style suffixes are kept.
        val version = versionName.orEmpty().trim().replace(Regex("[^A-Za-z0-9._+-]"), "-").ifEmpty { "0" }
        return "${AppIdentity.NAME}/$version ($contact)"
    }
}

/** Reads `versionName` from the PackageManager once (R15-02: version from the build). */
@Singleton
class UserAgentProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    val value: String by lazy { UserAgent.format(versionName()) }

    private fun versionName(): String? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName
    }.getOrNull()
}
