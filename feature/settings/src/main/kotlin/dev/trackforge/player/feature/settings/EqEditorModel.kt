package dev.trackforge.player.feature.settings

import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.data.eq.EqLimits
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure band-editor state (§19.5 Band editor, §12 [R12-04]): two working slots for A/B compare,
 * the entry snapshot for Revert, and every edit operation. The ViewModel pushes [current] to the
 * engine through an [dev.trackforge.player.core.data.eq.EqEditSession] (live preview).
 *
 * - On entry A = B = baseline and B is active, so edits go to B while A keeps the original.
 * - [toggleAb] switches which slot is heard (and edited).
 * - [revert] drops both slots back to the entry baseline.
 * - [commit] (Save) makes the heard slot the new baseline.
 */
data class EqEditorModel(
    val baseline: EqPreset,
    val a: EqPreset = baseline,
    val b: EqPreset = baseline,
    val active: Slot = Slot.B,
) {
    enum class Slot { A, B }

    val current: EqPreset get() = if (active == Slot.A) a else b

    /** True when anything differs from the entry baseline (enables Revert / Save). */
    val dirty: Boolean get() = !sameSound(a, baseline) || !sameSound(b, baseline)

    /** True when A and B differ, so the A/B toggle is audible. */
    val abDiffers: Boolean get() = !sameSound(a, b)

    val canAddBand: Boolean get() = current.bands.size < EqLimits.MAX_BANDS

    fun edit(transform: (EqPreset) -> EqPreset): EqEditorModel {
        val next = sanitize(transform(current))
        return if (active == Slot.A) copy(a = next) else copy(b = next)
    }

    fun updateBand(index: Int, transform: (EqBandSpec) -> EqBandSpec): EqEditorModel = edit { p ->
        if (index !in p.bands.indices) return@edit p
        p.copy(bands = p.bands.toMutableList().also { it[index] = transform(it[index]) })
    }

    fun addBand(): EqEditorModel = edit { p ->
        if (p.bands.size >= EqLimits.MAX_BANDS) return@edit p
        p.copy(bands = p.bands + EqBandSpec(type = "Peak", freqHz = 1000f, gainDb = 0f, q = 1f, enabled = true))
    }

    fun removeBand(index: Int): EqEditorModel = edit { p ->
        if (index !in p.bands.indices) return@edit p
        p.copy(bands = p.bands.toMutableList().also { it.removeAt(index) })
    }

    fun setPreamp(db: Float): EqEditorModel = edit { it.copy(preampDb = db) }

    fun resetFlat(): EqEditorModel = edit { it.copy(preampDb = 0f, bands = EqPresetStore.defaultTenBand()) }

    /**
     * Curve-handle drag: x sets frequency (log), y sets gain for peak/shelf bands. LP/HP/notch have
     * no gain, so their vertical drag sets Q instead ([qFromDrag]).
     */
    fun dragBand(index: Int, freqHz: Float, gainDb: Float, qFromDrag: Float?): EqEditorModel =
        updateBand(index) { band ->
            val type = EqResponse.parseType(band.type) ?: EqResponse.Type.Peak
            if (hasGain(type)) {
                band.copy(freqHz = roundFreq(freqHz), gainDb = roundGain(gainDb))
            } else {
                band.copy(freqHz = roundFreq(freqHz), q = qFromDrag?.let(::roundQ) ?: band.q)
            }
        }

    fun toggleAb(): EqEditorModel = copy(active = if (active == Slot.A) Slot.B else Slot.A)

    fun select(slot: Slot): EqEditorModel = copy(active = slot)

    /** Copies the heard slot into the other one. */
    fun copyToOther(): EqEditorModel = if (active == Slot.A) copy(b = a) else copy(a = b)

    fun revert(): EqEditorModel = EqEditorModel(baseline)

    fun commit(): EqEditorModel = EqEditorModel(current)

    companion object {
        fun sameSound(x: EqPreset, y: EqPreset): Boolean = x.preampDb == y.preampDb && x.bands == y.bands

        fun sanitize(p: EqPreset): EqPreset = EqLimits.clampPreset(
            p.copy(preampDb = if (p.preampDb.isFinite()) p.preampDb else 0f),
        )

        fun hasGain(type: EqResponse.Type): Boolean =
            type == EqResponse.Type.Peak || type == EqResponse.Type.LowShelf || type == EqResponse.Type.HighShelf

        fun roundGain(v: Float): Float = ((v * 10f).roundToInt() / 10f).coerceIn(EqLimits.GAIN)
        fun roundQ(v: Float): Float = ((v * 100f).roundToInt() / 100f).coerceIn(EqLimits.Q)
        fun roundFreq(v: Float): Float {
            val f = v.coerceIn(EqLimits.FREQ)
            return when {
                f < 100f -> (f * 10f).roundToInt() / 10f
                f < 1000f -> f.roundToInt().toFloat()
                else -> (f / 10f).roundToInt() * 10f
            }.coerceIn(EqLimits.FREQ)
        }
    }
}

/** Numeric-entry validation for band fields and the preamp (§19.5, §18.9 [R18.9-03]). */
object EqNumeric {
    sealed interface Parsed {
        data class Ok(val value: Float) : Parsed
        data class Bad(val message: String) : Parsed
    }

    /** Accepts "1000", "1.5k", "1,5" (decimal comma) and a trailing unit (Hz, kHz, dB). */
    fun parse(text: String, range: ClosedFloatingPointRange<Float>, unit: String = ""): Parsed {
        var t = text.trim().lowercase(Locale.ROOT).replace(',', '.')
        if (t.isEmpty()) return Parsed.Bad("Enter a value")
        var mult = 1f
        t = t.removeSuffix("hz").removeSuffix("db").trim()
        if (t.endsWith("k")) {
            mult = 1000f
            t = t.dropLast(1).trim()
        }
        t = t.removePrefix("+")
        val v = t.toFloatOrNull()?.times(mult) ?: return Parsed.Bad("Not a number")
        if (!v.isFinite()) return Parsed.Bad("Not a number")
        if (v < range.start || v > range.endInclusive) {
            return Parsed.Bad("Range ${fmt(range.start)}–${fmt(range.endInclusive)}$unit")
        }
        return Parsed.Ok(v)
    }

    /**
     * Text a field shows after its value changed (curve drag, slider, commit): what the user typed
     * is kept while it still parses to [value], so committing "10000" does not become "10k", and an
     * outside change replaces it with [format] of the new value.
     */
    fun resync(text: String, value: Float, parse: (String) -> Parsed, format: (Float) -> String): String {
        val p = parse(text)
        val tolerance = 1e-4f * maxOf(1f, kotlin.math.abs(value))
        return if (p is Parsed.Ok && kotlin.math.abs(p.value - value) <= tolerance) text else format(value)
    }

    fun parseFreq(text: String) = parse(text, EqLimits.FREQ, " Hz")
    fun parseGain(text: String) = parse(text, EqLimits.GAIN, " dB")
    fun parseQ(text: String) = parse(text, EqLimits.Q)
    fun parsePreamp(text: String) = parse(text, EqLimits.PREAMP, " dB")

    fun fmt(v: Float): String =
        if (v == v.roundToInt().toFloat()) v.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", v).trimEnd('0').trimEnd('.')

    fun formatHz(hz: Float): String =
        if (hz >= 1000f) String.format(Locale.ROOT, "%.2fk", hz / 1000f).replace(Regex("\\.?0+k$"), "k") else fmt(hz)
}

/**
 * Response-curve geometry for the editor canvas. Pure (no Compose types) so hit-testing and the
 * plotted values are unit-testable. The y axis spans ±[rangeDb].
 */
object EqCurve {
    const val POINTS = 256
    const val RANGE_DB = 24.0

    /**
     * §12 [R12-02] clamp line on the plot at the live engine rate, or null when it falls beyond the
     * plotted band range (at 96 kHz the limit is 43.2 kHz, so nothing is ever clamped).
     */
    fun clampZoneHz(engineRateHz: Int): Double? {
        if (engineRateHz <= 0) return null
        val limit = EqResponse.clampLimitHz(engineRateHz.toDouble())
        return limit.takeIf { it < EqResponse.MAX_HZ }
    }

    /** True when the engine clamps [band] at [engineRateHz] (R12-02; stored value unchanged). */
    fun isClamped(band: EqBandSpec, engineRateHz: Int): Boolean =
        EqResponse.isClamped(toResponseBand(band), engineRateHz.toDouble())

    /** Flag text for a clamped band, naming the live rate and the applied limit. */
    fun clampMessage(engineRateHz: Int): String {
        val limit = EqResponse.clampLimitHz(engineRateHz.toDouble()).toFloat()
        return "Above 0.45 × the ${EqNumeric.formatHz(engineRateHz.toFloat())}Hz engine rate: the engine " +
            "applies this band at ${EqNumeric.formatHz(limit)}Hz (stored value kept)."
    }

    fun toResponseBand(b: EqBandSpec): EqResponse.Band = EqResponse.Band(
        type = EqResponse.parseType(b.type) ?: EqResponse.Type.Peak,
        freqHz = b.freqHz,
        gainDb = b.gainDb,
        q = b.q,
        enabled = b.enabled,
    )

    /** dB values of the total response on [freqs] at [sampleRate] (the live engine rate; §12 engine math). */
    fun responseDb(
        preset: EqPreset,
        freqs: DoubleArray,
        sampleRate: Double = EqResponse.DISPLAY_SAMPLE_RATE,
    ): DoubleArray = EqResponse.totalResponseDb(preset.bands.map(::toResponseBand), preset.preampDb, freqs, sampleRate)

    /** Handle position in 0..1 plot fractions: x from frequency, y from gain (or the curve for LP/HP/notch). */
    fun handleFraction(
        preset: EqPreset,
        index: Int,
        rangeDb: Double = RANGE_DB,
        sampleRate: Double = EqResponse.DISPLAY_SAMPLE_RATE,
    ): Pair<Double, Double> {
        val b = preset.bands[index]
        val rb = toResponseBand(b)
        val x = EqResponse.freqToFraction(b.freqHz.toDouble())
        val gain = if (EqEditorModel.hasGain(rb.type)) {
            b.gainDb.toDouble()
        } else {
            EqResponse.bandResponseDb(rb.copy(enabled = true), doubleArrayOf(b.freqHz.toDouble()), sampleRate)[0]
        }
        return x to EqResponse.gainToFraction(gain, rangeDb)
    }

    /**
     * Index of the band handle nearest to ([x], [y]) in pixels within [radiusPx], or null.
     * Disabled bands still have handles so they can be moved.
     */
    fun hitTest(
        preset: EqPreset,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radiusPx: Float,
        rangeDb: Double = RANGE_DB,
    ): Int? {
        var best: Int? = null
        var bestD = Float.MAX_VALUE
        for (i in preset.bands.indices) {
            val (fx, fy) = handleFraction(preset, i, rangeDb)
            val d = hypot(fx.toFloat() * width - x, fy.toFloat() * height - y)
            if (d <= radiusPx && d < bestD) {
                best = i
                bestD = d
            }
        }
        return best
    }

    /** Pixel position → (frequency, gain). */
    fun valueAt(x: Float, y: Float, width: Float, height: Float, rangeDb: Double = RANGE_DB): Pair<Float, Float> {
        val f = EqResponse.fractionToFreq((x / width).toDouble()).toFloat()
        val g = EqResponse.fractionToGain((y / height).toDouble(), rangeDb).toFloat()
        return f to g
    }

    /** Vertical drag on a gainless band: up raises Q (×2 per quarter of the plot height). */
    fun qAfterDrag(startQ: Float, dyPx: Float, height: Float): Float {
        if (height <= 0f) return startQ
        val factor = Math.pow(2.0, (-dyPx / (height / 4f)).toDouble()).toFloat()
        return (startQ * factor).coerceIn(EqLimits.Q)
    }

    /** Grid frequencies for the canvas labels. */
    val GRID_HZ = listOf(20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10_000f, 20_000f)
}
