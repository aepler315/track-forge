package dev.trackforge.player.core.common

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Magnitude response of the parametric EQ (§12 [R12-04], §19.5 band editor curve).
 *
 * A line-for-line Kotlin port of `BiquadCoeffs::Design` in
 * `engine/audio/src/main/cpp/engine/dsp_biquad.h` (the [R12-03] matched design of BN-230, float64,
 * the same 10 Hz floor, 0.45 × fs centre clamp of [R12-02] and Q 0.1–10 clamp), so the curve the
 * editor draws is the response the engine applies. The C++ writes the shared vectors
 * `engine/audio/src/test/cpp/eq_vectors.tsv` (ctest `eq_shared_vectors` keeps them current) and
 * [EqResponseTest] checks this port against every row.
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

    /**
     * §12 [R12-03]/[R12-06] matched design, a line-for-line port of `BiquadCoeffs::Design` (BN-230):
     * impulse-invariant poles, a numerator magnitude-matched to the RBJ analog prototype at DC, at
     * the band frequency and at 0.45 × fs, smooth blends to impulse-invariant zeros for sharp
     * zeros, and the inverse-of-the-mirror trick for cuts. Returns [IDENTITY] for bypassed bands.
     * `engine/audio/src/test/cpp/eq_vectors.tsv` pins this against the C++ (EqResponseTest).
     */
    fun design(band: Band, sampleRate: Double = DISPLAY_SAMPLE_RATE): Coeffs {
        if (!band.enabled || band.type == Type.Bypass || sampleRate <= 0.0) return IDENTITY
        if (band.type == Type.Peak && abs(band.gainDb) <= 1e-6f) return IDENTITY
        val fs = sampleRate
        var f0 = band.freqHz.toDouble()
        if (f0.isNaN()) return IDENTITY
        if (f0 < 10.0) f0 = 10.0
        if (f0 > fs * ENGINE_CLAMP_RATIO) f0 = fs * ENGINE_CLAMP_RATIO
        var q = band.q.toDouble()
        if (q.isNaN()) return IDENTITY
        if (q < 0.1) q = 0.1
        if (q > 10.0) q = 10.0
        val gainDb = band.gainDb.toDouble()
        if (gainDb.isNaN()) return IDENTITY
        val t = band.type
        val gained = t == Type.Peak || t == Type.LowShelf || t == Type.HighShelf
        var a = if (gained) 10.0.pow(gainDb / 40.0) else 1.0
        val inv = (t == Type.Peak && a < 1.0) || (t == Type.LowShelf && a < 1.0) || (t == Type.HighShelf && a > 1.0)
        if (inv) a = 1.0 / a
        val sA = sqrt(a)
        var fp = f0
        var qp = q
        var fz = f0
        var qz = q
        when (t) {
            Type.Peak -> {
                qp = q * a
                qz = q / a
            }
            Type.LowShelf -> {
                fp = f0 / sA
                fz = f0 * sA
            }
            Type.HighShelf -> {
                fp = f0 * sA
                fz = f0 / sA
            }
            else -> Unit
        }
        val (a1, a2) = impulseInvariant(fp, qp, fs)
        val up = ENGINE_CLAMP_RATIO * fs
        fun target(f: Double): Double = analogMagSq(t, f0, a, q, f) * polyMagSq(a1, a2, TWO_PI * f / fs)
        var b0: Double
        var b1: Double
        var b2: Double
        when (t) {
            Type.HighPass -> {
                val s = sin(0.5 * TWO_PI * f0 / fs)
                val g = sqrt(target(f0)) / (4.0 * s * s)
                b0 = g
                b1 = -2.0 * g
                b2 = g
            }
            Type.Notch -> {
                val c = cos(TWO_PI * f0 / fs)
                val gd = (1.0 + a1 + a2) / (2.0 - 2.0 * c)
                val gn = sqrt(analogMagSq(t, f0, a, q, 0.5 * fs)) * (1.0 - a1 + a2) / (2.0 + 2.0 * c)
                val mu = 0.5 * smoothstep(0.125 * fs, ENGINE_CLAMP_RATIO * fs, f0)
                val g = gd.pow(1.0 - mu) * gn.pow(mu)
                b0 = g
                b1 = -2.0 * g * c
                b2 = g
            }
            else -> {
                val h0 = if (t == Type.LowShelf) a * a else 1.0
                val dc = 1.0 + a1 + a2
                val bb0 = h0 * h0 * dc * dc
                val ft = if (t == Type.Peak || t == Type.LowPass) f0 else fz
                val half = 0.5 * up
                val fm = if (ft <= half) ft else half + 0.3 * up * tanh((ft - half) / (0.3 * up))
                val p = phis(TWO_PI * fm / fs)
                val u = phis(TWO_PI * up / fs)
                val r1 = target(fm) - bb0 * p[0]
                val r2 = target(up) - bb0 * u[0]
                val det = p[1] * u[2] - p[2] * u[1]
                var bb1 = (r1 * u[2] - p[2] * r2) / det
                var bb2 = (p[1] * r2 - r1 * u[1]) / det
                if (t != Type.LowPass) {
                    val lam = smoothstep(1.0, 3.0, qz) * (1.0 - smoothstep(0.30 * fs, 0.40 * fs, fz))
                    if (lam > 0.0) {
                        val (c1, c2) = impulseInvariant(fz, qz, fs)
                        val zdc = 1.0 + c1 + c2
                        val g2 = bb0 / (zdc * zdc)
                        val zny = 1.0 - c1 + c2
                        bb1 = (1.0 - lam) * bb1 + lam * g2 * zny * zny
                        bb2 = (1.0 - lam) * bb2 + lam * (-4.0 * g2 * c2)
                    }
                }
                val floorNy = 0.25 * target(0.5 * fs)
                if (bb1 < floorNy) bb1 = floorNy
                val f = factor(bb0, bb1, bb2) ?: return designRbj(band, sampleRate)
                b0 = f[0]
                b1 = f[1]
                b2 = f[2]
            }
        }
        val c = if (inv) Coeffs(1.0 / b0, a1 / b0, a2 / b0, b1 / b0, b2 / b0) else Coeffs(b0, b1, b2, a1, a2)
        return if (isStable(c)) c else designRbj(band, sampleRate)
    }

    /** Strictly inside the (a1, a2) stability triangle, all coefficients finite (C++ `IsStable`). */
    fun isStable(c: Coeffs): Boolean {
        if (!c.b0.isFinite() || !c.b1.isFinite() || !c.b2.isFinite() || !c.a1.isFinite() || !c.a2.isFinite()) return false
        return abs(c.a2) < 1.0 && abs(c.a1) < 1.0 + c.a2
    }

    /** |H(jΩ)|² of the RBJ analog prototype (C++ `AnalogMagSq`); [a] = 10^(dB/40). */
    fun analogMagSq(t: Type, f0: Double, a: Double, q: Double, hz: Double): Double {
        val x = hz / f0
        val x2 = x * x
        val sA = sqrt(a)
        fun m(c2: Double, c1: Double, c0: Double): Double {
            val re = c0 - c2 * x2
            val im = c1 * x
            return re * re + im * im
        }
        return when (t) {
            Type.Peak -> m(1.0, a / q, 1.0) / m(1.0, 1.0 / (a * q), 1.0)
            Type.LowShelf -> a * a * m(1.0, sA / q, a) / m(a, sA / q, 1.0)
            Type.HighShelf -> a * a * m(a, sA / q, 1.0) / m(1.0, sA / q, a)
            Type.LowPass -> 1.0 / m(1.0, 1.0 / q, 1.0)
            Type.HighPass -> x2 * x2 / m(1.0, 1.0 / q, 1.0)
            Type.Notch -> m(1.0, 0.0, 1.0) / m(1.0, 1.0 / q, 1.0)
            Type.Bypass -> 1.0
        }
    }

    /** Analog prototype response in dB for one [band] at [freqHz] (same clamps as [design]). */
    fun analogDb(band: Band, freqHz: Double, sampleRate: Double = DISPLAY_SAMPLE_RATE): Double {
        if (!band.enabled || band.type == Type.Bypass) return 0.0
        val f0 = band.freqHz.toDouble().coerceIn(10.0, sampleRate * ENGINE_CLAMP_RATIO)
        val q = band.q.toDouble().coerceIn(0.1, 10.0)
        val gained = band.type == Type.Peak || band.type == Type.LowShelf || band.type == Type.HighShelf
        val a = if (gained) 10.0.pow(band.gainDb.toDouble() / 40.0) else 1.0
        return 10.0 * log10(analogMagSq(band.type, f0, a, q, freqHz).coerceAtLeast(1e-24))
    }

    private const val TWO_PI = 2.0 * PI

    private fun impulseInvariant(fn: Double, q: Double, fs: Double): Pair<Double, Double> {
        val w = TWO_PI * fn / fs
        val z = 1.0 / (2.0 * q)
        val e = exp(-z * w)
        val c1 = if (z < 1.0) -2.0 * e * cos(sqrt(1.0 - z * z) * w) else -2.0 * e * cosh(sqrt(z * z - 1.0) * w)
        return c1 to e * e
    }

    private fun phis(w: Double): DoubleArray {
        val s = sin(0.5 * w)
        val p1 = s * s
        val p0 = 1.0 - p1
        return doubleArrayOf(p0, p1, 4.0 * p0 * p1)
    }

    private fun polyMagSq(c1: Double, c2: Double, w: Double): Double {
        val p = phis(w)
        val d = 1.0 + c1 + c2
        val n = 1.0 - c1 + c2
        return d * d * p[0] + n * n * p[1] - 4.0 * c2 * p[2]
    }

    private fun smoothstep(e0: Double, e1: Double, x: Double): Double {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    private fun factor(p0: Double, p1: Double, p2: Double): DoubleArray? {
        val s0 = sqrt(if (p0 > 0.0) p0 else 0.0)
        val s1 = sqrt(if (p1 > 0.0) p1 else 0.0)
        val w = 0.5 * (s0 + s1)
        if (!(w > 0.0)) return null
        val d = w * w + p2
        val b1 = 0.5 * (s0 - s1)
        if (d < 0.0) return doubleArrayOf(0.5 * w, b1, 0.5 * w)
        val b0 = 0.5 * (w + sqrt(d))
        return doubleArrayOf(b0, b1, -p2 / (4.0 * b0))
    }

    /**
     * Plain prewarped-bilinear RBJ cookbook section (C++ `DesignRbj`): the never-expected
     * fallback of [design] and the "independent RBJ evaluation" of §21.3 [R21.3-13].
     */
    fun designRbj(band: Band, sampleRate: Double = DISPLAY_SAMPLE_RATE): Coeffs {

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
