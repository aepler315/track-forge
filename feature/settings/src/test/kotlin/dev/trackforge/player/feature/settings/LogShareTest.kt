package dev.trackforge.player.feature.settings

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** §19.15 Export logs (BN-266): one file under the FileProvider-exposed cache/shared/ directory. */
class LogShareTest {
    @Test
    fun `writes the log under cache shared and replaces earlier shares`(@TempDir cache: File) {
        File(cache, WseqShare.SHARE_DIR).mkdirs()
        File(File(cache, WseqShare.SHARE_DIR), "old.wseq").writeText("x")

        val file = LogShare.writeShareFile(cache, "line 1\nline 2\n")

        assertThat(file.parentFile).isEqualTo(File(cache, WseqShare.SHARE_DIR))
        assertThat(file.name).isEqualTo(LogShare.FILE_NAME)
        assertThat(file.readText()).isEqualTo("line 1\nline 2\n")
        assertThat(file.parentFile!!.list()!!.toList()).containsExactly(LogShare.FILE_NAME)
    }
}
