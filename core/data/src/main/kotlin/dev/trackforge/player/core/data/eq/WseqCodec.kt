package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.WseqEnvelope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream

/** §12 [R12-01] parameter ranges shared by the band editor, the `.wseq` codec and AutoEq. */
object EqLimits {
    const val MAX_BANDS = 16
    const val MIN_FREQ_HZ = 10f
    const val MAX_FREQ_HZ = 24_000f
    const val MIN_GAIN_DB = -18f
    const val MAX_GAIN_DB = 18f
    const val MIN_Q = 0.1f
    const val MAX_Q = 10f
    const val MIN_PREAMP_DB = -24f
    const val MAX_PREAMP_DB = 6f

    val FREQ = MIN_FREQ_HZ..MAX_FREQ_HZ
    val GAIN = MIN_GAIN_DB..MAX_GAIN_DB
    val Q = MIN_Q..MAX_Q
    val PREAMP = MIN_PREAMP_DB..MAX_PREAMP_DB

    fun clampBand(b: EqBandSpec): EqBandSpec = b.copy(
        freqHz = b.freqHz.coerceIn(FREQ),
        gainDb = b.gainDb.coerceIn(GAIN),
        q = b.q.coerceIn(Q),
    )

    fun clampPreset(p: EqPreset): EqPreset = p.copy(
        preampDb = p.preampDb.coerceIn(PREAMP),
        bands = p.bands.take(MAX_BANDS).map(::clampBand),
    )
}

/**
 * `.wseq` interchange codec (§20.3 [R20-12], §20.4 [R20-14], [R20-16], [R20-17]).
 *
 * Import is hardened: the file must be a `{format: "wseq", version, payload}` envelope of at most
 * [MAX_BYTES]; a newer major is refused with a clear message; JSON nesting is capped at
 * [MAX_DEPTH] before parsing; non-finite numbers, unknown band types and more than
 * [EqLimits.MAX_BANDS] bands reject the whole file (never partially applied, like AutoEq §12
 * [R12-05]); in-range-type but out-of-range values are clamped to the §12 ranges and reported;
 * unknown keys are ignored. Call [decode] off the main thread.
 */
object WseqCodec {
    const val FORMAT = "wseq"
    const val VERSION = 1
    const val MAX_BYTES = 256 * 1024
    const val MAX_DEPTH = 32
    const val MAX_NAME_CHARS = 80
    const val FILE_EXTENSION = ".wseq"
    const val MIME_TYPE = "application/json"

    /**
     * Export MIME for ACTION_CREATE_DOCUMENT. With application/json some providers append ".json"
     * to the suggested name; the extension `.wseq` is frozen (R20-13) and octet-stream is one of
     * the R20-16 accepted types.
     */
    const val EXPORT_MIME_TYPE = "application/octet-stream"

    /** U+FEFF written as a code point so the source holds no literal byte-order mark. */
    private val BOM: Char = 0xFEFF.toChar()

    sealed interface Result {
        data class Ok(val preset: EqPreset, val warnings: List<String> = emptyList()) : Result
        data class Error(val message: String) : Result
    }

    private val json = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(preset: EqPreset): String =
        json.encodeToString(
            WseqEnvelope.serializer(),
            WseqEnvelope(format = FORMAT, version = VERSION, payload = preset.copy(builtIn = false)),
        )

    /** Suggested file name for export (ACTION_CREATE_DOCUMENT). */
    fun fileName(preset: EqPreset): String {
        val base = preset.name.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .take(MAX_NAME_CHARS)
            .ifBlank { "eq-preset" }
        return base + FILE_EXTENSION
    }

    /**
     * Reads at most [MAX_BYTES] + 1 bytes so an oversize stream is detected without buffering it.
     * Returns null when the stream is larger than [MAX_BYTES].
     */
    fun readCapped(input: InputStream, maxBytes: Int = MAX_BYTES): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Result {
        if (bytes.size > MAX_BYTES) return tooLarge()
        return decodeText(String(bytes, Charsets.UTF_8))
    }

    fun decode(raw: String): Result {
        if (raw.length > MAX_BYTES || raw.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return tooLarge()
        return decodeText(raw)
    }

    private fun tooLarge() = Result.Error("File is larger than ${MAX_BYTES / 1024} KB")

    private fun decodeText(input: String): Result {
        val text = input.removePrefix(BOM.toString()).trim()
        if (text.isEmpty()) return Result.Error("File is empty")
        if (nestingDepth(text) > MAX_DEPTH) return Result.Error("JSON is nested deeper than $MAX_DEPTH levels")
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: Throwable) {
            return Result.Error("Not valid JSON")
        }
        val env = root as? JsonObject ?: return Result.Error("Not a .wseq file (expected a JSON object)")
        val format = (env["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return Result.Error("Not a .wseq file (missing \"format\")")
        if (!format.equals(FORMAT, ignoreCase = true)) {
            return Result.Error("Not a .wseq file (format \"${format.take(40)}\")")
        }
        val versionPrim = env["version"] as? JsonPrimitive
        // An integer major (R20-12); a major too large for Int is still "newer", not "invalid".
        val version = versionPrim?.takeIf { !it.isString }?.content?.toBigIntegerOrNull()
            ?.let { if (it > Int.MAX_VALUE.toBigInteger()) Int.MAX_VALUE else it.toInt() }
            ?: return Result.Error("Missing or invalid \"version\"")
        if (version < 1) return Result.Error("Invalid version $version")
        if (version > VERSION) {
            return Result.Error(
                "This preset was made by a newer app version (.wseq v$version; this app reads up to v$VERSION)",
            )
        }
        val payload = env["payload"] as? JsonObject ?: return Result.Error("Missing \"payload\" object")
        return decodePayload(payload)
    }

    private fun decodePayload(p: JsonObject): Result {
        val warnings = mutableListOf<String>()
        val name = (p["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.filterNot { it.isISOControl() }?.trim()?.take(MAX_NAME_CHARS)
            ?.ifBlank { null } ?: "Imported EQ"

        val preamp = when (val r = number(p["preampDb"], "preampDb", default = 0.0)) {
            is Num.Bad -> return Result.Error(r.message)
            is Num.Ok -> r.value
        }
        val preampClamped = preamp.coerceIn(EqLimits.MIN_PREAMP_DB.toDouble(), EqLimits.MAX_PREAMP_DB.toDouble())
        if (preampClamped != preamp) warnings += "Preamp ${fmt(preamp)} dB clamped to ${fmt(preampClamped)} dB"

        val bandsEl = p["bands"]
        val bandsArr: JsonArray = when (bandsEl) {
            null, JsonNull -> JsonArray(emptyList())
            is JsonArray -> bandsEl
            else -> return Result.Error("\"bands\" must be a list")
        }
        if (bandsArr.size > EqLimits.MAX_BANDS) {
            return Result.Error("${bandsArr.size} bands; at most ${EqLimits.MAX_BANDS} are supported")
        }
        val bands = ArrayList<EqBandSpec>(bandsArr.size)
        val errors = mutableListOf<String>()
        bandsArr.forEachIndexed { i, el ->
            val label = "Band ${i + 1}"
            val o = el as? JsonObject
            if (o == null) {
                errors += "$label: not an object"
                return@forEachIndexed
            }
            val typeRaw = (o["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "Peak"
            val type = EqResponse.parseType(typeRaw)
            if (type == null) {
                errors += "$label: unsupported type \"${typeRaw.take(24)}\""
                return@forEachIndexed
            }
            val f = number(o["freqHz"], "$label freqHz", 1000.0)
            val g = number(o["gainDb"], "$label gainDb", 0.0)
            val q = number(o["q"], "$label q", 1.0)
            val bad = listOf(f, g, q).filterIsInstance<Num.Bad>()
            if (bad.isNotEmpty()) {
                errors += bad.map { it.message }
                return@forEachIndexed
            }
            val fv = (f as Num.Ok).value
            val gv = (g as Num.Ok).value
            val qv = (q as Num.Ok).value
            val enabled = (o["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.content
                ?.toBooleanStrictOrNull() ?: true
            val spec = EqBandSpec(
                type = canonicalLabel(type),
                freqHz = fv.toFloat(),
                gainDb = gv.toFloat(),
                q = qv.toFloat(),
                enabled = enabled,
            )
            val clamped = EqLimits.clampBand(spec)
            if (clamped != spec) warnings += "$label: values clamped to the supported range"
            bands += clamped
        }
        if (errors.isNotEmpty()) return Result.Error(errors.joinToString("\n"))
        return Result.Ok(
            EqPreset(name = name, preampDb = preampClamped.toFloat(), bands = bands, builtIn = false),
            warnings,
        )
    }

    /** Stored labels match [EqPresetStore.typeLabel] so the editor dropdown shows them. */
    fun canonicalLabel(type: EqResponse.Type): String = when (type) {
        EqResponse.Type.Peak -> "Peak"
        EqResponse.Type.LowShelf -> "LowShelf"
        EqResponse.Type.HighShelf -> "HighShelf"
        EqResponse.Type.LowPass -> "LowPass"
        EqResponse.Type.HighPass -> "HighPass"
        EqResponse.Type.Notch -> "Notch"
        EqResponse.Type.Bypass -> "Bypass"
    }

    private sealed interface Num {
        data class Ok(val value: Double) : Num
        data class Bad(val message: String) : Num
    }

    private fun number(el: JsonElement?, field: String, default: Double): Num {
        if (el == null || el is JsonNull) return Num.Ok(default)
        val prim = el as? JsonPrimitive ?: return Num.Bad("$field: not a number")
        if (prim.isString) return Num.Bad("$field: not a number")
        val v = prim.content.toDoubleOrNull() ?: return Num.Bad("$field: not a number")
        if (!v.isFinite()) return Num.Bad("$field: non-finite number")
        return Num.Ok(v)
    }

    /** Max `{`/`[` nesting outside string literals, computed without building a tree. */
    internal fun nestingDepth(text: String): Int {
        var depth = 0
        var max = 0
        var inString = false
        var escape = false
        for (ch in text) {
            if (inString) {
                when {
                    escape -> escape = false
                    ch == '\\' -> escape = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{', '[' -> {
                    depth++
                    if (depth > max) max = depth
                }
                '}', ']' -> depth--
            }
        }
        return max
    }

    private fun fmt(v: Double) = String.format(java.util.Locale.ROOT, "%.1f", v)
}
