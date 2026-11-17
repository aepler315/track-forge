package dev.trackforge.player.core.common

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dev.trackforge.player.core.common.EqResponse.Band
import dev.trackforge.player.core.common.EqResponse.Type
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs

class EqResponseTest {

    private val fs = 48_000.0

    /**
     * BN-230 / §12 [R12-04]: the curve editor draws exactly what the engine applies. Every row of
     * the C++-generated `eq_vectors.tsv` (kept current by ctest `eq_shared_vectors`) is
     * recomputed here: coefficients and the magnitude at seven frequencies.
     */
    @Test
    fun `design reproduces the engine's shared vectors`() {
        val file = File(repoRoot(), "engine/audio/src/test/cpp/eq_vectors.tsv")
        val rows = file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertThat(rows.size).isAtLeast(1000)
        val freqs = doubleArrayOf(20.0, 100.0, 1000.0, 5000.0, 10000.0, 16000.0, 20000.0)
        for (line in rows) {
            val f = line.split('\t')
            val type = Type.entries[f[0].toInt()]
            val rate = f[1].toDouble()
            val band = Band(type, f[2].toFloat(), f[3].toFloat(), f[4].toFloat())
            val c = EqResponse.design(band, rate)
            val want = (5..9).map { f[it].toDouble() }
            val got = listOf(c.b0, c.b1, c.b2, c.a1, c.a2)
            for (k in 0 until 5) {
                assertWithMessage("$line coefficient $k").that(got[k])
                    .isWithin(1e-9 * maxOf(1.0, abs(want[k]))).of(want[k])
            }
            for ((i, hz) in freqs.withIndex()) {
                val raw = f[10 + i]
                if (raw == "nan") continue
                val wantDb = raw.toDouble()
                if (wantDb < -100.0) continue // notch floor: both sides clamp differently
                assertWithMessage("$line dB@$hz").that(EqResponse.magnitudeDb(c, hz, rate)).isWithin(1e-6).of(wantDb)
            }
        }
    }

    @Test
    fun `peak reaches its gain at the centre frequency`() {
        for (g in listOf(-18f, -6f, 3f, 12f, 18f)) {
            val c = EqResponse.design(Band(Type.Peak, 2000f, g, 2f), fs)
            // Exact match point, except where the sharp-zero blend (BN-230) moves it by a few µdB.
            assertThat(EqResponse.magnitudeDb(c, 2000.0, fs)).isWithin(1e-4).of(g.toDouble())
        }
    }

    @Test
    fun `shelves reach full gain at DC and follow the analog prototype at the top`() {
        // R12-06 matched design: exact at DC; at the top of the range it follows the analog
        // prototype (which, unlike the old bilinear, is not exactly 0 dB / full gain at 0.45 fs).
        val lsBand = Band(Type.LowShelf, 200f, 8f, 0.707f)
        val ls = EqResponse.design(lsBand, fs)
        assertThat(EqResponse.magnitudeDb(ls, 0.0, fs)).isWithin(1e-6).of(8.0)
        assertThat(EqResponse.magnitudeDb(ls, 21_600.0, fs)).isWithin(0.01).of(EqResponse.analogDb(lsBand, 21_600.0, fs))

        val hsBand = Band(Type.HighShelf, 6000f, -5f, 0.707f)
        val hs = EqResponse.design(hsBand, fs)
        assertThat(EqResponse.magnitudeDb(hs, 0.0, fs)).isWithin(1e-6).of(0.0)
        assertThat(EqResponse.magnitudeDb(hs, 21_600.0, fs)).isWithin(0.01).of(EqResponse.analogDb(hsBand, 21_600.0, fs))
    }

    @Test
    fun `R12-06 matched design tracks the analog prototype where the bilinear bent it`() {
        // Peak 12 kHz +18 dB Q 0.7 at 48 kHz: the old bilinear RBJ was 8.4 dB off near Nyquist (BN-201).
        val band = Band(Type.Peak, 12_000f, 18f, 0.7f)
        val matched = EqResponse.design(band, fs)
        val rbj = EqResponse.designRbj(band, fs)
        var worstMatched = 0.0
        var worstRbj = 0.0
        for (hz in EqResponse.logFrequencies(200, 20.0, 21_600.0)) {
            val analog = EqResponse.analogDb(band, hz, fs)
            worstMatched = maxOf(worstMatched, abs(EqResponse.magnitudeDb(matched, hz, fs) - analog))
            worstRbj = maxOf(worstRbj, abs(EqResponse.magnitudeDb(rbj, hz, fs) - analog))
        }
        assertThat(worstMatched).isLessThan(0.6)
        assertThat(worstRbj).isGreaterThan(5.0)
        // A band well below fs/4 is within the plan's ±0.1 dB.
        val mid = Band(Type.Peak, 3_000f, -9f, 2f)
        val c = EqResponse.design(mid, fs)
        for (hz in EqResponse.logFrequencies(200, 20.0, 21_600.0)) {
            assertThat(EqResponse.magnitudeDb(c, hz, fs)).isWithin(0.1).of(EqResponse.analogDb(mid, hz, fs))
        }
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "trackforge-design-plan.md").isFile && File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("repository root not found above ${File("").absolutePath}")
    }

    @Test
    fun `butterworth lowpass and highpass are -3 dB at the corner`() {
        val q = (1.0 / kotlin.math.sqrt(2.0)).toFloat()
        val lp = EqResponse.design(Band(Type.LowPass, 1000f, 0f, q), fs)
        assertThat(EqResponse.magnitudeDb(lp, 1000.0, fs)).isWithin(0.01).of(-3.0103)
        assertThat(EqResponse.magnitudeDb(lp, 10.0, fs)).isWithin(0.01).of(0.0)

        val hp = EqResponse.design(Band(Type.HighPass, 1000f, 0f, q), fs)
        assertThat(EqResponse.magnitudeDb(hp, 1000.0, fs)).isWithin(0.01).of(-3.0103)
        assertThat(EqResponse.magnitudeDb(hp, 20_000.0, fs)).isWithin(0.05).of(0.0)
    }

    @Test
    fun `notch is deep at the centre and transparent far away`() {
        val n = EqResponse.design(Band(Type.Notch, 3000f, 0f, 4f), fs)
        assertThat(EqResponse.magnitudeDb(n, 3000.0, fs)).isLessThan(-60.0)
        assertThat(EqResponse.magnitudeDb(n, 100.0, fs)).isWithin(0.01).of(0.0)
    }

    @Test
    fun `disabled, bypass and 0 dB peak bands are identity`() {
        assertThat(EqResponse.design(Band(Type.Peak, 1000f, 6f, 1f, enabled = false)).isIdentity).isTrue()
        assertThat(EqResponse.design(Band(Type.Bypass, 1000f, 6f, 1f)).isIdentity).isTrue()
        assertThat(EqResponse.design(Band(Type.Peak, 1000f, 0f, 1f)).isIdentity).isTrue()
        assertThat(EqResponse.design(Band(Type.Peak, Float.NaN, 6f, 1f)).isIdentity).isTrue()
    }

    @Test
    fun `total response sums band dB plus preamp`() {
        val a = Band(Type.Peak, 100f, 6f, 1f)
        val b = Band(Type.HighShelf, 8000f, -4f, 0.7f)
        val freqs = EqResponse.logFrequencies(64)
        val total = EqResponse.totalResponseDb(listOf(a, b), -3f, freqs, fs)
        val ra = EqResponse.bandResponseDb(a, freqs, fs)
        val rb = EqResponse.bandResponseDb(b, freqs, fs)
        for (i in freqs.indices) {
            assertThat(total[i]).isWithin(1e-9).of(ra[i] + rb[i] - 3.0)
        }
    }

    @Test
    fun `empty band set is flat at the preamp`() {
        val freqs = EqResponse.logFrequencies(16)
        EqResponse.totalResponseDb(emptyList(), -2.5f, freqs).forEach {
            assertThat(it).isWithin(1e-12).of(-2.5)
        }
    }

    @Test
    fun `log grid spans the plot range`() {
        val f = EqResponse.logFrequencies(256)
        assertThat(f.size).isEqualTo(256)
        assertThat(f.first()).isWithin(1e-9).of(10.0)
        assertThat(f.last()).isWithin(1e-6).of(24_000.0)
        for (i in 1 until f.size) assertThat(f[i]).isGreaterThan(f[i - 1])
    }

    @Test
    fun `bands above the engine ceiling are clamped in design and flagged`() {
        val band = Band(Type.Peak, 24_000f, 6f, 1f)
        assertThat(EqResponse.isClamped(band, fs)).isTrue()
        assertThat(EqResponse.isClamped(band, 96_000.0)).isFalse()
        val c = EqResponse.design(band, fs)
        val ref = EqResponse.design(band.copy(freqHz = (fs * 0.45).toFloat()), fs)
        assertThat(c.b0).isWithin(1e-6).of(ref.b0)
    }

    @Test
    fun `R12-02 clamp limit is 0_45 x the live engine rate`() {
        assertThat(EqResponse.ENGINE_CLAMP_RATIO).isEqualTo(0.45)
        // 44.1 kHz: limit 19 845 Hz; 48 kHz: 21 600 Hz; 96 kHz: 43 200 Hz (above the 24 kHz band range).
        val cases = mapOf(44_100.0 to 19_845.0, 48_000.0 to 21_600.0, 96_000.0 to 43_200.0)
        for ((rate, limit) in cases) {
            assertThat(EqResponse.clampLimitHz(rate)).isWithin(1e-9).of(limit)
            assertThat(EqResponse.isClamped(Band(Type.Peak, (limit - 1).toFloat(), 3f, 1f), rate)).isFalse()
            assertThat(EqResponse.isClamped(Band(Type.Peak, (limit + 1).toFloat(), 3f, 1f), rate)).isTrue()
        }
        // 20 kHz: clamped at 44.1 kHz, applied as stored at 48 and 96 kHz.
        val band = Band(Type.HighShelf, 20_000f, 3f, 0.7f)
        assertThat(EqResponse.isClamped(band, 44_100.0)).isTrue()
        assertThat(EqResponse.isClamped(band, 48_000.0)).isFalse()
        assertThat(EqResponse.isClamped(band, 96_000.0)).isFalse()
        // Disabled / bypassed bands and an unknown (0) rate are never flagged.
        assertThat(EqResponse.isClamped(band.copy(enabled = false), 44_100.0)).isFalse()
        assertThat(EqResponse.isClamped(band.copy(type = Type.Bypass), 44_100.0)).isFalse()
        assertThat(EqResponse.isClamped(band, 0.0)).isFalse()
    }

    @Test
    fun `design clamps between 0_45 and 0_49 x fs, matching the engine`() {
        val rate = 48_000.0
        val at = EqResponse.design(Band(Type.Peak, (rate * 0.45).toFloat(), 6f, 1f), rate)
        val above = EqResponse.design(Band(Type.Peak, (rate * 0.47).toFloat(), 6f, 1f), rate)
        assertThat(above.a1).isWithin(1e-9).of(at.a1)
        assertThat(above.b0).isWithin(1e-9).of(at.b0)
    }

    @Test
    fun `plot mappings round-trip`() {
        for (hz in listOf(10.0, 63.0, 1000.0, 15_000.0, 24_000.0)) {
            val t = EqResponse.freqToFraction(hz)
            assertThat(EqResponse.fractionToFreq(t)).isWithin(hz * 1e-9).of(hz)
        }
        assertThat(EqResponse.gainToFraction(18.0, 18.0)).isWithin(1e-12).of(0.0)
        assertThat(EqResponse.gainToFraction(-18.0, 18.0)).isWithin(1e-12).of(1.0)
        assertThat(EqResponse.fractionToGain(0.5, 18.0)).isWithin(1e-12).of(0.0)
        assertThat(EqResponse.fractionToGain(0.25, 24.0)).isWithin(1e-12).of(12.0)
    }

    @Test
    fun `type labels parse and unknown labels are rejected`() {
        assertThat(EqResponse.parseType("LowShelf")).isEqualTo(Type.LowShelf)
        assertThat(EqResponse.parseType(" hsc ")).isEqualTo(Type.HighShelf)
        assertThat(EqResponse.parseType("PK")).isEqualTo(Type.Peak)
        assertThat(EqResponse.parseType("allpass")).isNull()
    }
}
