package dev.trackforge.player.feature.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.trackforge.player.core.data.eq.WseqCodec
import dev.trackforge.player.core.model.EqPreset
import java.io.File

/**
 * `.wseq` share through the app's cache-scoped FileProvider (§20 [R20-16], BN-163).
 *
 * The file is written under `cache/shared/` (the only path `res/xml/file_paths.xml` exposes) and
 * offered with ACTION_SEND plus a temporary read grant on the content URI, never a file:// path.
 * Earlier shares are deleted first, so the directory holds at most one file.
 */
object WseqShare {
    /** Must match `res/xml/file_paths.xml` in :app. */
    const val SHARE_DIR = "shared"

    /** Matches the `${applicationId}.fileprovider` authority declared in the app manifest. */
    fun authority(packageName: String): String = "$packageName.fileprovider"

    /** Writes [preset] as `<name>.wseq` into [cacheDir]/[SHARE_DIR], replacing earlier shares. */
    fun writeShareFile(cacheDir: File, preset: EqPreset): File {
        val dir = File(cacheDir, SHARE_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) error("Cannot create ${dir.path}")
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, WseqCodec.fileName(preset))
        file.writeText(WseqCodec.encode(preset), Charsets.UTF_8)
        return file
    }

    /** Builds the chooser intent; call off the main thread (it writes the file). */
    fun shareIntent(context: Context, preset: EqPreset): Intent {
        val file = writeShareFile(context.cacheDir, preset)
        val uri = FileProvider.getUriForFile(context, authority(context.packageName), file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = WseqCodec.EXPORT_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, file.name)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share ${file.name}").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
