package dev.trackforge.player.feature.settings

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.eq.WseqCodec
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** §20 [R20-16] cache-scoped share: file location, name, content and cleanup (BN-163). */
class WseqShareTest {

    private val preset = EqPreset(
        id = "p1",
        name = "Bass: boost",
        preampDb = -2f,
        bands = listOf(EqBandSpec("LowShelf", 100f, 4f, 0.7f)),
    )

    @Test
    fun `writes one decodable wseq under cache shared and replaces earlier shares`(@TempDir cache: File) {
        val first = WseqShare.writeShareFile(cache, preset)
        assertThat(first.parentFile).isEqualTo(File(cache, WseqShare.SHARE_DIR))
        assertThat(first.name).isEqualTo("Bass_ boost.wseq")
        val decoded = WseqCodec.decode(first.readBytes())
        assertThat(decoded).isInstanceOf(WseqCodec.Result.Ok::class.java)
        assertThat((decoded as WseqCodec.Result.Ok).preset.bands).isEqualTo(preset.bands)

        val second = WseqShare.writeShareFile(cache, preset.copy(name = "Other"))
        assertThat(File(cache, WseqShare.SHARE_DIR).list()!!.toList()).containsExactly(second.name)
    }

    @Test
    fun `authority matches the manifest provider`() {
        assertThat(WseqShare.authority("dev.TrackForge.player.debug"))
            .isEqualTo("dev.TrackForge.player.debug.fileprovider")
    }
}
