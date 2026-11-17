package dev.trackforge.player.app.interchange

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * §20 [R20-16] / [R20-22]: the merged manifest routes VIEW/SEND of interchange files to
 * [InterchangeImportActivity] and declares the cache-scoped FileProvider (BN-163).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class InterchangeManifestTest {

    private val app get() = RuntimeEnvironment.getApplication()

    private fun handlers(intent: Intent): List<String> =
        app.packageManager.queryIntentActivities(intent.setPackage(app.packageName), 0)
            .map { it.activityInfo.name }

    @Test
    fun `VIEW and SEND of the R20-16 MIME types resolve to the import activity`() {
        val doc = Uri.parse("content://provider/document/7")
        for (type in listOf("application/json", "application/zip", "application/octet-stream")) {
            assertThat(handlers(Intent(Intent.ACTION_VIEW).setDataAndType(doc, type)))
                .contains(InterchangeImportActivity::class.java.name)
            assertThat(handlers(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, doc)))
                .contains(InterchangeImportActivity::class.java.name)
        }
    }

    @Test
    fun `a wseq path with an unhelpful MIME type still resolves`() {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("content://files.provider/root/My.Presets.wseq"), "text/plain")
        assertThat(handlers(intent)).contains(InterchangeImportActivity::class.java.name)
    }

    @Test
    fun `audio files are not claimed`() {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://p/song.flac"), "audio/flac")
        assertThat(handlers(intent)).doesNotContain(InterchangeImportActivity::class.java.name)
    }

    @Test
    fun `the FileProvider is private with grantable URIs`() {
        val info = app.packageManager.resolveContentProvider("${app.packageName}.fileprovider", PackageManager.GET_META_DATA)
        assertThat(info).isNotNull()
        assertThat(info!!.exported).isFalse()
        assertThat(info.grantUriPermissions).isTrue()
    }
}
