package dev.trackforge.player.core.common

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Magnitude response of the parametric EQ (§12 [R12-04], §19.5 band editor curve).
 *
 * A line-for-line Kotlin port of `BiquadCoeffs::Design` in
 * `engine/audio/src/main/cpp/engine/dsp_biquad.h` (RBJ cookbook, float64, the same 10 Hz floor,
 * 0.45 × fs centre clamp of [R12-02] and Q 0.1–10 clamp), so the curve the editor draws is the response the engine
 * applies. If the engine design changes (for example the Nyquist-matched peak/shelf of [R12-03]),
 * this port must change with it; the C++ host tests and [EqResponseTest] pin the shared values.
 *
 * Pure Kotlin, no Android types, so it is unit-testable and callable from any module.
 */
object EqResponse {

    /** Mirrors the C++ `EqBandType` ints. */
    enum class Type { Peak, LowShelf, HighShelf, LowPass, HighPass, Notch, Bypass }

    data class Band(
        val type: Type,
        val freqHz: Float,
        val gainDb: Float,
        val q: Float,
        val enabled: Boolean = true,
    )

    /** Normalized (a0 = 1) coefficients. */
    data class Coeffs(
        val b0: Double = 1.0,
        val b1: Double = 0.0,
        val b2: Double = 0.0,
        val a1: Double = 0.0,
        val a2: Double = 0.0,
    ) {
        val isIdentity: Boolean get() = this == IDENTITY
    }

    val IDENTITY = Coeffs()

    /** Engine default stream rate; the editor draws at this rate unless told otherwise. */
    const val DISPLAY_SAMPLE_RATE = 48_000.0

    /** Plot span (§12: bands 10 Hz–24 kHz). */
    const val MIN_HZ = 10.0
    const val MAX_HZ = 24_000.0

    /**
     * Engine design ceiling (§12 [R12-02], `kEqCentreClampRatio` in `dsp_biquad.h`): centres above
     * this fraction of the live engine rate are clamped by `Design`.
     */
    const val ENGINE_CLAMP_RATIO = 0.45

    /** Highest centre the engine applies unclamped at [sampleRate] (§12 [R12-02]). */
    fun clampLimitHz(sampleRate: Double): Double = sampleRate * ENGINE_CLAMP_RATIO

    /** RBJ design, identical to `BiquadCoeffs::Design`. Returns [IDENTITY] for bypassed bands. */
    fun design(band: Band, sampleRate: Double = DISPLAY_SAMPLE_RATE): Coeffs {
        if (!band.enabled || band.type == Type.Bypass || sampleRate <= 0.0) return IDENTITY
        if (band.type == Type.Peak && abs(band.gainDb) <= 1e-6f) return IDENTITY
        val fs = sampleRate
        var f = band.freqHz.toDouble()
        if (f.isNaN()) return IDENTITY
        if (f < 10.0) f = 10.0
        if (f > fs * ENGINE_CLAMP_RATIO) f = fs * ENGINE_CLAMP_RATIO
        var q = band.q.toDouble()
        if (q.isNaN()) return IDENTITY
        if (q < 0.1) q = 0.1
        if (q > 10.0) q = 10.0
        val gain = band.gainDb.toDouble()
        if (gain.isNaN()) return IDENTITY
        val a = 10.0.pow(gain / 40.0)
        val w0 = 2.0 * PI * f / fs
        val cosw = cos(w0)
        val sinw = sin(w0)
        val alpha = sinw / (2.0 * q)

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double
        when (band.type) {
            Type.Peak -> {
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosw
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosw
                a2 = 1.0 - alpha / a
            }
            Type.LowShelf -> {
                val k = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosw + k)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosw)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosw - k)
                a0 = (a + 1.0) + (a - 1.0) * cosw + k
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosw)
                a2 = (a + 1.0) + (a - 1.0) * cosw - k
            }
            Type.HighShelf -> {
                val k = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosw + k)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosw)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosw - k)
                a0 = (a + 1.0) - (a - 1.0) * cosw + k
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosw)
                a2 = (a + 1.0) - (a - 1.0) * cosw - k
            }
            Type.LowPass -> {
                b0 = (1.0 - cosw) * 0.5
                b1 = 1.0 - cosw
                b2 = (1.0 - cosw) * 0.5
                a0 = 1.0 + alpha
                a1 = -2.0 * cosw
                a2 = 1.0 - alpha
            }
            Type.HighPass -> {
                b0 = (1.0 + cosw) * 0.5
                b1 = -(1.0 + cosw)
                b2 = (1.0 + cosw) * 0.5
                a0 = 1.0 + alpha
                a1 = -2.0 * cosw
                a2 = 1.0 - alpha
            }
            Type.Notch -> {
                b0 = 1.0
                b1 = -2.0 * cosw
                b2 = 1.0
                a0 = 1.0 + alpha
                a1 = -2.0 * cosw
                a2 = 1.0 - alpha
            }
            Type.Bypass -> return IDENTITY
        }
        return Coeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** |H(e^jw)| in dB for one section at [freqHz]. Floors at −240 dB (notch centre). */
    fun magnitudeDb(c: Coeffs, freqHz: Double, sampleRate: Double = DISPLAY_SAMPLE_RATE): Double {
        if (c.isIdentity) return 0.0
        val w = 2.0 * PI * freqHz / sampleRate
        val cw = cos(w)
        val sw = sin(w)
        val c2w = cos(2.0 * w)
        val s2w = sin(2.0 * w)
        // Numerator / denominator evaluated at z^-1 = e^-jw.
        val nr = c.b0 + c.b1 * cw + c.b2 * c2w
        val ni = -(c.b1 * sw + c.b2 * s2w)
        val dr = 1.0 + c.a1 * cw + c.a2 * c2w
        val di = -(c.a1 * sw + c.a2 * s2w)
        val num = nr * nr + ni * ni
        val den = dr * dr + di * di
        if (den <= 0.0) return 0.0
        val ratio = num / den
        if (ratio <= 1e-24) return -240.0
        return 10.0 * log10(ratio)
    }

    /** [n] log-spaced frequencies from [minHz] to [maxHz] inclusive. */
    fun logFrequencies(n: Int = 256, minHz: Double = MIN_HZ, maxHz: Double = MAX_HZ): DoubleArray {
        require(n >= 2) { "n must be >= 2" }
        val lo = ln(minHz)
        val hi = ln(maxHz)
        return DoubleArray(n) { i -> exp(lo + (hi - lo) * i / (n - 1)) }
    }

    /**
     * Total response in dB (sum of every band's dB + preamp) at each of [freqs]. Coefficients are
     * designed once per band. Frequencies at or above Nyquist are evaluated just below it.
     */
    fun totalResponseDb(
        bands: List<Band>,
        preampDb: Float,
        freqs: DoubleArray,
        sampleRate: Double = DISPLAY_SAMPLE_RATE,
    ): DoubleArray {
        val coeffs = bands.map { design(it, sampleRate) }.filterNot { it.isIdentity }
        val nyq = sampleRate * 0.5 * 0.9999
        val pre = if (preampDb.isFinite()) preampDb.toDouble() else 0.0
        return DoubleArray(freqs.size) { i ->
            val f = freqs[i].coerceAtMost(nyq)
            var sum = pre
            for (c in coeffs) sum += magnitudeDb(c, f, sampleRate)
            sum
        }
    }

    /** One band's response in dB (no preamp), for per-band shading. */
    fun bandResponseDb(band: Band, freqs: DoubleArray, sampleRate: Double = DISPLAY_SAMPLE_RATE): DoubleArray =
        totalResponseDb(listOf(band), 0f, freqs, sampleRate)

    /**
     * True when the engine clamps this band's centre: it sits above 0.45 × [sampleRate], the live
     * engine rate. The stored value is unchanged; the editor flags the band (§12 [R12-02]).
     */
    fun isClamped(band: Band, sampleRate: Double = DISPLAY_SAMPLE_RATE): Boolean =
        band.enabled && band.type != Type.Bypass && sampleRate > 0.0 && band.freqHz > clampLimitHz(sampleRate)

    // ---- Plot mapping (log frequency on x, linear dB on y) ----------------------------------

    /** Frequency → 0..1 on a log axis spanning [minHz]..[maxHz]. */
    fun freqToFraction(freqHz: Double, minHz: Double = MIN_HZ, maxHz: Double = MAX_HZ): Double {
        val f = freqHz.coerceIn(minHz, maxHz)
        return (ln(f) - ln(minHz)) / (ln(maxHz) - ln(minHz))
    }

    /** Inverse of [freqToFraction]. */
    fun fractionToFreq(fraction: Double, minHz: Double = MIN_HZ, maxHz: Double = MAX_HZ): Double {
        val t = fraction.coerceIn(0.0, 1.0)
        return exp(ln(minHz) + (ln(maxHz) - ln(minHz)) * t)
    }

    /** dB → 0..1 where 0 is the top ([rangeDb]) and 1 the bottom (−[rangeDb]). */
    fun gainToFraction(gainDb: Double, rangeDb: Double): Double =
        ((rangeDb - gainDb.coerceIn(-rangeDb, rangeDb)) / (2.0 * rangeDb))

    /** Inverse of [gainToFraction]. */
    fun fractionToGain(fraction: Double, rangeDb: Double): Double =
        rangeDb - fraction.coerceIn(0.0, 1.0) * 2.0 * rangeDb

    /** Maps a stored type label (as written by the band editor, AutoEq or `.wseq`) to [Type]. */
    fun parseType(raw: String): Type? = when (raw.trim().lowercase()) {
        "peak", "pk", "peaking", "bell" -> Type.Peak
        "lowshelf", "ls", "lsc" -> Type.LowShelf
        "highshelf", "hs", "hsc" -> Type.HighShelf
        "lowpass", "lp", "lpf", "lpq" -> Type.LowPass
        "highpass", "hp", "hpf", "hpq" -> Type.HighPass
        "notch", "no" -> Type.Notch
        "bypass" -> Type.Bypass
        else -> null
    }
}
