package dev.trackforge.player.feature.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * §19.15 Export logs (BN-266): the redacted log text is written under `cache/shared/` (the only
 * path the app's FileProvider exposes, shared with [WseqShare]) and offered with ACTION_SEND plus
 * a temporary read grant on the content URI. Earlier shares are deleted first.
 */
object LogShare {
    const val FILE_NAME = "trackforge-log.txt"

    fun writeShareFile(cacheDir: File, text: String): File {
        val dir = File(cacheDir, WseqShare.SHARE_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) error("Cannot create ${dir.path}")
        dir.listFiles()?.forEach { it.delete() }
        return File(dir, FILE_NAME).apply { writeText(text, Charsets.UTF_8) }
    }

    /** Builds the chooser intent; call off the main thread (it writes the file). */
    fun shareIntent(context: Context, text: String): Intent {
        val file = writeShareFile(context.cacheDir, text)
        val uri = FileProvider.getUriForFile(context, WseqShare.authority(context.packageName), file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, file.name)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Export logs").apply { addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
