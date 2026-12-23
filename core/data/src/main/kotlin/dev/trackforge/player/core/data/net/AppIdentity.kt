package dev.trackforge.player.core.data.net

import android.content.Context

/**
 * The one place the app names itself to online services [R15-02].
 *
 * [CONTACT] is the project contact that MusicBrainz and LRCLIB require in the User-Agent. It
 * must be a project URL or mailbox, never a personal one and never a placeholder. Until the
 * owner supplies the public contact this is the project's repository URL (BN-445): change it
 * here and nowhere else.
 */
object AppIdentity {
    const val APP_NAME = "TrackForge"
    const val CONTACT = "https://github.com/aepler315/track-forge"

    /** `App/Version (contact)`, the form MusicBrainz documents. */
    fun userAgent(versionName: String?, contact: String = CONTACT): String {
        val version = versionName?.trim().orEmpty()
            .replace(Regex("[^A-Za-z0-9._+-]"), "-")
            .ifEmpty { "0" }
        return "$APP_NAME/$version ($contact)"
    }

    /** User-Agent with the installed build's `versionName`, read from PackageManager. */
    fun userAgent(context: Context): String {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        return userAgent(versionName)
    }
}
