package dev.trackforge.player.core.data.eq

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.engine.audio.EqBandType
import dev.trackforge.player.core.model.EqPreset
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

/** §20 [R20-12], [R20-14], [R20-17] hardened `.wseq` import. */
class WseqCodecTest {

    private fun ok(raw: String): WseqCodec.Result.Ok {
        val r = WseqCodec.decode(raw)
        assertThat(r).isInstanceOf(WseqCodec.Result.Ok::class.java)
        return r as WseqCodec.Result.Ok
    }

    private fun err(raw: String): String {
        val r = WseqCodec.decode(raw)
        assertThat(r).isInstanceOf(WseqCodec.Result.Error::class.java)
        return (r as WseqCodec.Result.Error).message
    }

    private fun env(payload: String, version: String = "1", format: String = "\"wseq\"") =
        """{"format":$format,"version":$version,"payload":$payload}"""

    @Test
    fun `round trip keeps name preamp and bands`() {
        val p = EqPreset(
            id = "x",
            name = "HD 600",
            preampDb = -6.5f,
            bands = listOf(
                EqBandSpec("Peak", 105f, -3.5f, 0.7f),
                EqBandSpec("LowShelf", 60f, 4f, 0.71f, enabled = false),
                EqBandSpec("Notch", 3000f, 0f, 5f),
            ),
            builtIn = true,
        )
        val back = ok(WseqCodec.encode(p)).preset
        assertThat(back.name).isEqualTo("HD 600")
        assertThat(back.preampDb).isEqualTo(-6.5f)
        assertThat(back.bands).isEqualTo(p.bands)
        assertThat(back.builtIn).isFalse()
        assertThat(WseqCodec.encode(p)).contains("\"format\": \"wseq\"")
    }

    @Test
    fun `bare payload and foreign formats are refused`() {
        assertThat(err("""{"name":"X","bands":[]}""")).contains("format")
        assertThat(err(env("{}", format = "\"wsviz\""))).contains("wsviz")
        assertThat(err(env("{}", format = "\"\""))).contains("format")
        assertThat(err("[1,2]")).contains("object")
        assertThat(err("not json")).contains("JSON")
        assertThat(err("")).contains("empty")
    }

    @Test
    fun `newer major is refused with a clear message and older majors are read`() {
        assertThat(err(env("{}", version = "2"))).contains("newer")
        assertThat(err(env("{}", version = "0"))).contains("version")
        assertThat(err(env("{}", version = "\"1\""))).contains("version")
        assertThat(err("""{"format":"wseq","payload":{}}""")).contains("version")
        ok(env("""{"name":"Old","bands":[]}""", version = "1"))
    }

    @Test
    fun `unknown keys are ignored`() {
        val r = ok(
            """{"format":"wseq","version":1,"extra":{"a":1},"payload":{"name":"N","colour":"red",
               "bands":[{"type":"Peak","freqHz":500,"gainDb":2,"q":1,"future":true}]}}""",
        )
        assertThat(r.preset.bands.single().freqHz).isEqualTo(500f)
    }

    @Test
    fun `non-finite numbers reject the file`() {
        assertThat(err(env("""{"name":"N","preampDb":1e999}"""))).contains("non-finite")
        assertThat(err(env("""{"name":"N","bands":[{"type":"Peak","freqHz":1e400,"gainDb":0,"q":1}]}""")))
            .contains("non-finite")
        // NaN / Infinity literals are not JSON numbers.
        val nan = WseqCodec.decode(env("""{"name":"N","preampDb":NaN}"""))
        assertThat(nan).isInstanceOf(WseqCodec.Result.Error::class.java)
        assertThat(err(env("""{"name":"N","preampDb":"3"}"""))).contains("not a number")
    }

    @Test
    fun `out-of-range values are clamped with warnings`() {
        val r = ok(env("""{"name":"N","preampDb":12,"bands":[{"type":"Peak","freqHz":5,"gainDb":40,"q":0.01}]}"""))
        assertThat(r.preset.preampDb).isEqualTo(EqLimits.MAX_PREAMP_DB)
        val b = r.preset.bands.single()
        assertThat(b.freqHz).isEqualTo(EqLimits.MIN_FREQ_HZ)
        assertThat(b.gainDb).isEqualTo(EqLimits.MAX_GAIN_DB)
        assertThat(b.q).isEqualTo(EqLimits.MIN_Q)
        assertThat(r.warnings).hasSize(2)
    }

    @Test
    fun `unknown band types and too many bands reject the whole file`() {
        assertThat(err(env("""{"name":"N","bands":[{"type":"AllPass","freqHz":100,"gainDb":0,"q":1}]}""")))
            .contains("unsupported type")
        val seventeen = (1..17).joinToString(",") { """{"type":"Peak","freqHz":${it * 100},"gainDb":1,"q":1}""" }
        assertThat(err(env("""{"name":"N","bands":[$seventeen]}"""))).contains("17 bands")
        assertThat(err(env("""{"name":"N","bands":{}}"""))).contains("list")
    }

    @Test
    fun `type aliases are canonicalised`() {
        val r = ok(env("""{"name":"N","bands":[{"type":"hsc","freqHz":8000,"gainDb":-2,"q":0.7}]}"""))
        assertThat(r.preset.bands.single().type).isEqualTo("HighShelf")
    }

    @Test
    fun `size and nesting caps are enforced before parsing`() {
        val big = env("""{"name":"${"a".repeat(WseqCodec.MAX_BYTES)}"}""")
        assertThat(err(big)).contains("KB")
        val deep = "[".repeat(40) + "]".repeat(40)
        assertThat(err(deep)).contains("nested")
        assertThat(WseqCodec.nestingDepth("""{"a":"[[[[{{{{"}""")).isEqualTo(1)
        assertThat(WseqCodec.decode(ByteArray(WseqCodec.MAX_BYTES + 1))).isInstanceOf(WseqCodec.Result.Error::class.java)
    }

    @Test
    fun `BOM is accepted and names are sanitised`() {
        val r = ok(0xFEFF.toChar() + env("""{"name":"  Bad\u0007Name  "}"""))
        assertThat(r.preset.name).isEqualTo("BadName")
        assertThat(ok(env("""{"name":"   "}""")).preset.name).isEqualTo("Imported EQ")
    }

    @Test
    fun `readCapped stops past the cap`() {
        assertThat(WseqCodec.readCapped(ByteArrayInputStream(ByteArray(100)), 100)).hasLength(100)
        assertThat(WseqCodec.readCapped(ByteArrayInputStream(ByteArray(101)), 100)).isNull()
    }

    @Test
    fun `export file name is safe`() {
        assertThat(WseqCodec.fileName(EqPreset(name = "My/EQ: v2"))).isEqualTo("My_EQ_ v2.wseq")
        assertThat(WseqCodec.fileName(EqPreset(name = " "))).isEqualTo("eq-preset.wseq")
    }

    @Test
    fun `a huge major version is refused as newer, not as invalid`() {
        assertThat(err(env("{}", version = "99999999999999999999"))).contains("newer app version")
        assertThat(err(env("{}", version = "-99999999999999999999"))).contains("Invalid version")
    }

    @Test
    fun `engine and curve read every label the same way`() {
        val labels = listOf(
            "Peak", "pk", "bell", "peaking", "LowShelf", "lsc", "HighShelf", "hs", "LowPass", "lpq",
            "HPF", "hpq", "Notch", "no", "Bypass", "garbage", "",
        )
        for (label in labels) {
            val curve = EqResponse.parseType(label) ?: EqResponse.Type.Peak
            assertThat(EqPresetStore.parseType(label).name).isEqualTo(curve.name)
        }
        assertThat(EqPresetStore.parseType("lpq")).isEqualTo(EqBandType.LowPass)
    }
}
