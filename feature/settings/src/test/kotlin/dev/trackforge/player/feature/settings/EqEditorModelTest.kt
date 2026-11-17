package dev.trackforge.player.feature.settings

import com.google.common.truth.Truth.assertThat
import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.data.eq.EqLimits
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import org.junit.jupiter.api.Test

/** §19.5 Band editor: A/B slots, Revert/Save, edit operations and curve geometry. */
class EqEditorModelTest {

    private val base = EqPreset(
        id = "working",
        name = "Working",
        preampDb = -3f,
        bands = listOf(
            EqBandSpec("Peak", 1000f, 4f, 1f),
            EqBandSpec("LowPass", 12_000f, 0f, 0.71f),
        ),
    )

    @Test
    fun `entry state has identical slots, B active and nothing dirty`() {
        val m = EqEditorModel(base)
        assertThat(m.active).isEqualTo(EqEditorModel.Slot.B)
        assertThat(m.current).isEqualTo(base)
        assertThat(m.dirty).isFalse()
        assertThat(m.abDiffers).isFalse()
    }

    @Test
    fun `edits change only the active slot and A keeps the original for comparison`() {
        val m = EqEditorModel(base).updateBand(0) { it.copy(gainDb = -6f) }
        assertThat(m.b.bands[0].gainDb).isEqualTo(-6f)
        assertThat(m.a).isEqualTo(base)
        assertThat(m.dirty).isTrue()
        assertThat(m.abDiffers).isTrue()

        val heardA = m.toggleAb()
        assertThat(heardA.active).isEqualTo(EqEditorModel.Slot.A)
        assertThat(heardA.current).isEqualTo(base)
        assertThat(heardA.toggleAb().current.bands[0].gainDb).isEqualTo(-6f)
    }

    @Test
    fun `editing while A is heard edits A`() {
        val m = EqEditorModel(base).toggleAb().setPreamp(-10f)
        assertThat(m.a.preampDb).isEqualTo(-10f)
        assertThat(m.b.preampDb).isEqualTo(-3f)
    }

    @Test
    fun `copy to other makes both slots match`() {
        val m = EqEditorModel(base).setPreamp(-8f).copyToOther()
        assertThat(m.a.preampDb).isEqualTo(-8f)
        assertThat(m.abDiffers).isFalse()
        assertThat(m.dirty).isTrue()
    }

    @Test
    fun `revert returns to the entry baseline and save moves the baseline`() {
        val edited = EqEditorModel(base).setPreamp(-12f).removeBand(1)
        val reverted = edited.revert()
        assertThat(reverted.current).isEqualTo(base)
        assertThat(reverted.dirty).isFalse()

        val saved = edited.commit()
        assertThat(saved.baseline.preampDb).isEqualTo(-12f)
        assertThat(saved.dirty).isFalse()
        assertThat(saved.revert().current.preampDb).isEqualTo(-12f)
    }

    @Test
    fun `band count is capped at 16 and removal ignores bad indices`() {
        var m = EqEditorModel(base.copy(bands = emptyList()))
        repeat(20) { m = m.addBand() }
        assertThat(m.current.bands).hasSize(EqLimits.MAX_BANDS)
        assertThat(m.canAddBand).isFalse()
        assertThat(m.removeBand(99).current.bands).hasSize(EqLimits.MAX_BANDS)
        assertThat(m.removeBand(0).current.bands).hasSize(EqLimits.MAX_BANDS - 1)
    }

    @Test
    fun `edits are clamped to R12-01 ranges and non-finite preamp is dropped`() {
        val m = EqEditorModel(base)
            .updateBand(0) { it.copy(freqHz = 1f, gainDb = 99f, q = 0f) }
            .setPreamp(Float.NaN)
        assertThat(m.current.bands[0].freqHz).isEqualTo(EqLimits.MIN_FREQ_HZ)
        assertThat(m.current.bands[0].gainDb).isEqualTo(EqLimits.MAX_GAIN_DB)
        assertThat(m.current.bands[0].q).isEqualTo(EqLimits.MIN_Q)
        assertThat(m.current.preampDb).isEqualTo(0f)
        assertThat(EqEditorModel(base).setPreamp(20f).current.preampDb).isEqualTo(EqLimits.MAX_PREAMP_DB)
        assertThat(EqEditorModel(base).setPreamp(-30f).current.preampDb).isEqualTo(EqLimits.MIN_PREAMP_DB)
    }

    @Test
    fun `dragging a peak sets frequency and gain, dragging a lowpass sets Q`() {
        val m = EqEditorModel(base).dragBand(0, 2_345f, 5.04f, qFromDrag = 3f)
        assertThat(m.current.bands[0].freqHz).isEqualTo(2_350f)
        assertThat(m.current.bands[0].gainDb).isEqualTo(5f)
        assertThat(m.current.bands[0].q).isEqualTo(1f)

        val lp = EqEditorModel(base).dragBand(1, 8_000f, 10f, qFromDrag = 2.346f)
        assertThat(lp.current.bands[1].freqHz).isEqualTo(8_000f)
        assertThat(lp.current.bands[1].gainDb).isEqualTo(0f)
        assertThat(lp.current.bands[1].q).isEqualTo(2.35f)
    }

    @Test
    fun `reset flat restores ten flat bands at 0 dB preamp`() {
        val m = EqEditorModel(base).resetFlat()
        assertThat(m.current.bands).hasSize(10)
        assertThat(m.current.bands.all { it.gainDb == 0f }).isTrue()
        assertThat(m.current.preampDb).isEqualTo(0f)
    }

    // ---- Numeric entry ------------------------------------------------------------------------

    @Test
    fun `numeric entry parses units, k suffix and decimal comma`() {
        assertThat(EqNumeric.parseFreq("1000")).isEqualTo(EqNumeric.Parsed.Ok(1000f))
        assertThat(EqNumeric.parseFreq("1.5k")).isEqualTo(EqNumeric.Parsed.Ok(1500f))
        assertThat(EqNumeric.parseFreq("2,5 kHz")).isEqualTo(EqNumeric.Parsed.Ok(2500f))
        assertThat(EqNumeric.parseGain("+3.5 dB")).isEqualTo(EqNumeric.Parsed.Ok(3.5f))
        assertThat(EqNumeric.parseQ("0.71")).isEqualTo(EqNumeric.Parsed.Ok(0.71f))
        assertThat(EqNumeric.parsePreamp("-24")).isEqualTo(EqNumeric.Parsed.Ok(-24f))
    }

    @Test
    fun `numeric entry rejects junk, non-finite and out-of-range values`() {
        assertThat(EqNumeric.parseFreq("")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(EqNumeric.parseFreq("abc")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(EqNumeric.parseFreq("NaN")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(EqNumeric.parseFreq("Infinity")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat((EqNumeric.parseFreq("5") as EqNumeric.Parsed.Bad).message).contains("10")
        assertThat(EqNumeric.parseFreq("30k")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(EqNumeric.parseGain("19")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(EqNumeric.parseQ("0.05")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(EqNumeric.parsePreamp("7")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
    }

    @Test
    fun `typing a five-digit frequency survives commit and outside changes resync the text`() {
        val format = { v: Float -> EqNumeric.formatHz(v) }
        var value = 1000f
        var text = format(value)
        // Keystrokes only edit the text; nothing is applied until Done / focus loss.
        // "1" is out of range and only shows an error; the value stays 1000 throughout.
        for (t in listOf("1", "10", "100", "1000", "10000")) text = t
        assertThat(EqNumeric.parseFreq("1")).isInstanceOf(EqNumeric.Parsed.Bad::class.java)
        assertThat(value).isEqualTo(1000f)
        value = (EqNumeric.parseFreq(text) as EqNumeric.Parsed.Ok).value
        text = EqNumeric.resync(text, value, EqNumeric::parseFreq, format)
        assertThat(value).isEqualTo(10_000f)
        assertThat(text).isEqualTo("10000")

        // Equivalent spellings are kept; a curve drag to another value replaces the text.
        assertThat(EqNumeric.resync("1k", 1000f, EqNumeric::parseFreq, format)).isEqualTo("1k")
        assertThat(EqNumeric.resync("500", 2000f, EqNumeric::parseFreq, format)).isEqualTo("2k")
        assertThat(EqNumeric.resync("junk", 63f, EqNumeric::parseFreq, format)).isEqualTo("63")
    }

    @Test
    fun `numeric formatting is compact`() {
        assertThat(EqNumeric.fmt(3f)).isEqualTo("3")
        assertThat(EqNumeric.fmt(0.71f)).isEqualTo("0.71")
        assertThat(EqNumeric.fmt(-2.5f)).isEqualTo("-2.5")
        assertThat(EqNumeric.formatHz(1500f)).isEqualTo("1.5k")
        assertThat(EqNumeric.formatHz(2000f)).isEqualTo("2k")
        assertThat(EqNumeric.formatHz(63f)).isEqualTo("63")
    }

    // ---- Curve geometry ---------------------------------------------------------------------

    @Test
    fun `curve uses the engine response and includes the preamp`() {
        val freqs = doubleArrayOf(1000.0, 20.0)
        val r = EqCurve.responseDb(base, freqs)
        // Peak +4 dB at 1 kHz, preamp -3 dB, the 12 kHz lowpass is ~0 dB at 1 kHz.
        assertThat(r[0]).isWithin(0.05).of(1.0)
        assertThat(r[1]).isWithin(0.05).of(-3.0)
    }

    @Test
    fun `handles sit at band frequency and gain, lowpass handles on the band response`() {
        val (x, y) = EqCurve.handleFraction(base, 0, rangeDb = 24.0)
        assertThat(x).isWithin(1e-9).of(EqResponse.freqToFraction(1000.0))
        assertThat(y).isWithin(1e-9).of(EqResponse.gainToFraction(4.0, 24.0))
        val (_, lpY) = EqCurve.handleFraction(base, 1, rangeDb = 24.0)
        // Butterworth-ish lowpass is about -3 dB at its corner.
        assertThat(EqResponse.fractionToGain(lpY, 24.0)).isWithin(0.2).of(-3.0)
    }

    @Test
    fun `hit test picks the nearest handle in radius and value mapping inverts`() {
        val w = 1000f
        val h = 400f
        val (fx, fy) = EqCurve.handleFraction(base, 0)
        val px = fx.toFloat() * w
        val py = fy.toFloat() * h
        assertThat(EqCurve.hitTest(base, px + 5f, py - 5f, w, h, radiusPx = 20f)).isEqualTo(0)
        assertThat(EqCurve.hitTest(base, 0f, 0f, w, h, radiusPx = 20f)).isNull()

        val (f, g) = EqCurve.valueAt(px, py, w, h)
        assertThat(f.toDouble()).isWithin(1.0).of(1000.0)
        assertThat(g.toDouble()).isWithin(0.01).of(4.0)
    }

    @Test
    fun `vertical drag on gainless bands scales Q within range`() {
        assertThat(EqCurve.qAfterDrag(1f, -100f, 400f)).isWithin(1e-4f).of(2f)
        assertThat(EqCurve.qAfterDrag(1f, 100f, 400f)).isWithin(1e-4f).of(0.5f)
        assertThat(EqCurve.qAfterDrag(8f, -1000f, 400f)).isEqualTo(EqLimits.MAX_Q)
        assertThat(EqCurve.qAfterDrag(1f, 50f, 0f)).isEqualTo(1f)
    }

    @Test
    fun `target descriptions name the preset and profile`() {
        assertThat(EqBandEditorViewModel.describe(null)).contains("global")
        assertThat(
            EqBandEditorViewModel.describe(dev.trackforge.player.core.data.eq.EqEditTarget.Global, globalEqOn = false),
        ).contains("Equalizer is off")
        val p = dev.trackforge.player.core.model.OutputProfile("WIRED", "Wired headphones")
        assertThat(
            EqBandEditorViewModel.describe(
                dev.trackforge.player.core.data.eq.EqEditTarget.BoundPreset("x", "HD 650", p),
            ),
        ).contains("HD 650")
        assertThat(
            EqBandEditorViewModel.describe(
                dev.trackforge.player.core.data.eq.EqEditTarget.BoundBuiltIn("flat", "Flat", p),
            ),
        ).contains("Custom")
    }

    @Test
    fun `R12-02 flag follows the live engine rate at 0_45 x fs`() {
        val band = EqBandSpec("HighShelf", 20_500f, 3f, 0.7f)
        // 44.1 kHz → 19 845 Hz limit, 48 kHz → 21 600 Hz, 96 kHz → 43 200 Hz.
        assertThat(EqCurve.isClamped(band, 44_100)).isTrue()
        assertThat(EqCurve.isClamped(band, 48_000)).isFalse()
        assertThat(EqCurve.isClamped(band, 96_000)).isFalse()
        assertThat(EqCurve.isClamped(band.copy(freqHz = 22_000f), 48_000)).isTrue()
        assertThat(EqCurve.isClamped(band.copy(enabled = false), 44_100)).isFalse()

        assertThat(EqCurve.clampZoneHz(44_100)).isWithin(1e-6).of(19_845.0)
        assertThat(EqCurve.clampZoneHz(48_000)).isWithin(1e-6).of(21_600.0)
        assertThat(EqCurve.clampZoneHz(96_000)).isNull() // beyond the 24 kHz plot: nothing drawn
        assertThat(EqCurve.clampZoneHz(0)).isNull()

        assertThat(EqCurve.clampMessage(44_100)).contains("44.1kHz")
        assertThat(EqCurve.clampMessage(44_100)).contains("0.45")
        assertThat(EqCurve.clampMessage(48_000)).contains("48kHz")
        assertThat(EqCurve.clampMessage(48_000)).contains("21.6kHz")
    }

    @Test
    fun `curve is computed at the engine rate`() {
        val preset = base.copy(bands = listOf(EqBandSpec("Peak", 21_000f, 6f, 1f)))
        val freqs = doubleArrayOf(21_000.0)
        val at48 = EqCurve.responseDb(preset, freqs, 48_000.0)[0]
        val at44 = EqCurve.responseDb(preset, freqs, 44_100.0)[0]
        // At 44.1 kHz the 21 kHz band is clamped to 19.8 kHz, so the plotted value differs.
        assertThat(at48).isNotWithin(0.01).of(at44)
    }
}
