package dev.trackforge.player.app.interchange

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.app.interchange.InterchangeIntent.Source
import org.junit.jupiter.api.Test

/** §20 [R20-16]/[R20-22] VIEW/SEND routing for the interchange handler (BN-163). */
class InterchangeIntentTest {

    private val doc = "content://com.android.providers.downloads.documents/document/42"

    @Test
    fun `VIEW reads the data uri`() {
        assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_VIEW, doc, null, null))
            .isEqualTo(Source.Document(doc))
    }

    @Test
    fun `SEND reads EXTRA_STREAM, then ClipData, never data`() {
        assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_SEND, "content://x/ignored", doc, null))
            .isEqualTo(Source.Document(doc))
        assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_SEND, null, null, doc))
            .isEqualTo(Source.Document(doc))
        assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_SEND, doc, null, null))
            .isInstanceOf(Source.Invalid::class.java)
    }

    @Test
    fun `missing files, other actions and non-content schemes are refused`() {
        assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_VIEW, null, null, null))
            .isInstanceOf(Source.Invalid::class.java)
        assertThat(InterchangeIntent.source("android.intent.action.MAIN", doc, null, null))
            .isInstanceOf(Source.Invalid::class.java)
        assertThat(InterchangeIntent.source(null, doc, null, null)).isInstanceOf(Source.Invalid::class.java)
        for (uri in listOf("file:///sdcard/a.wseq", "https://example.com/a.wseq", "a.wseq")) {
            assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_VIEW, uri, null, null))
                .isInstanceOf(Source.Invalid::class.java)
        }
        assertThat(InterchangeIntent.source(InterchangeIntent.ACTION_VIEW, "CONTENT://a/b.wseq", null, null))
            .isInstanceOf(Source.Document::class.java)
    }

    @Test
    fun `a valid file waits for confirmation and an invalid one is rejected without writing`() {
        val ok = dev.trackforge.player.core.data.eq.WseqCodec.Result.Ok(
            dev.trackforge.player.core.model.EqPreset(id = "x", name = "HD 600"),
            warnings = listOf("gain clamped"),
        )
        val confirm = ImportUi.afterValidation(ok)
        assertThat(confirm).isEqualTo(ImportUi.Confirm(ok))
        confirm as ImportUi.Confirm
        assertThat(confirm.presetName).isEqualTo("HD 600")
        assertThat(confirm.clampedValues).isEqualTo(1)

        val rejected = ImportUi.afterValidation(dev.trackforge.player.core.data.eq.WseqCodec.Result.Error("Not a .wseq file"))
        assertThat(rejected).isEqualTo(ImportUi.Done(imported = false, message = "Import rejected: Not a .wseq file"))
    }
}
