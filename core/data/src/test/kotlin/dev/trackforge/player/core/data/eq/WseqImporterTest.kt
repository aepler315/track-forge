package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.data.output.MapSettings
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** §20 [R20-16]/[R20-17]: the shared `.wseq` import path behind the presets screen and VIEW/SEND. */
class WseqImporterTest {

    private val preset = EqPreset(
        id = "hd600",
        name = "HD 600",
        preampDb = -6f,
        bands = listOf(EqBandSpec("Peak", 105f, -3f, 0.7f)),
    )

    @Test
    fun `a valid file is added under a fresh id and becomes the working set`() = runTest {
        val store = EqPresetStore(MapSettings())
        val outcome = WseqImporter(store).importBytes(WseqCodec.encode(preset).toByteArray())
        assertThat(outcome).isInstanceOf(WseqImporter.Outcome.Imported::class.java)
        val imported = (outcome as WseqImporter.Outcome.Imported).preset
        assertThat(imported.id).isNotEqualTo("hd600")
        assertThat(imported.builtIn).isFalse()
        assertThat(store.getLibrary().map { it.id }).contains(imported.id)
        assertThat(store.getWorking().name).isEqualTo("HD 600")
        assertThat(outcome.message).isEqualTo("Imported “HD 600”")
    }

    @Test
    fun `clamped values are reported`() = runTest {
        val wild = WseqCodec.encode(preset.copy(bands = listOf(EqBandSpec("Peak", 105f, 40f, 0.7f))))
        val outcome = WseqImporter(EqPresetStore(MapSettings())).importBytes(wild.toByteArray())
        assertThat(outcome.message).contains("values clamped")
    }

    @Test
    fun `invalid input is rejected and nothing is written`() = runTest {
        val settings = MapSettings()
        val store = EqPresetStore(settings)
        val importer = WseqImporter(store)
        for (bad in listOf("not json", "{\"format\":\"wseq\",\"version\":9,\"payload\":{}}", "")) {
            val outcome = importer.importBytes(bad.toByteArray())
            assertThat(outcome).isInstanceOf(WseqImporter.Outcome.Rejected::class.java)
            assertThat(outcome.message).startsWith("Import rejected: ")
        }
        assertThat(settings.raw(EqPresetStore.LIBRARY_KEY)).isEmpty()
        assertThat(settings.raw(EqPresetStore.WORKING_KEY)).isEmpty()
    }

    @Test
    fun `oversize or unreadable input is rejected`() {
        val r = WseqImporter.classify(null)
        assertThat(r).isInstanceOf(WseqCodec.Result.Error::class.java)
        assertThat((r as WseqCodec.Result.Error).message).contains("256 KB")
        val big = ByteArray(WseqCodec.MAX_BYTES + 1) { ' '.code.toByte() }
        assertThat(WseqImporter.classify(big)).isInstanceOf(WseqCodec.Result.Error::class.java)
    }

    @Test
    fun `other interchange formats get a not-supported-yet message`() {
        val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 0, 0)
        assertThat((WseqImporter.classify(zip) as WseqCodec.Result.Error).message).contains("not supported yet")
        for (format in listOf("wsviz", "wsmix", "wsbak")) {
            val json = "{\"format\":\"$format\",\"version\":1,\"payload\":{}}".toByteArray()
            val msg = (WseqImporter.classify(json) as WseqCodec.Result.Error).message
            assertThat(msg).contains(".$format")
            assertThat(msg).contains("not supported yet")
        }
        // An unknown format keeps the codec's own message.
        val other = "{\"format\":\"other\",\"version\":1,\"payload\":{}}".toByteArray()
        assertThat((WseqImporter.classify(other) as WseqCodec.Result.Error).message).contains("Not a .wseq file")
    }
}
