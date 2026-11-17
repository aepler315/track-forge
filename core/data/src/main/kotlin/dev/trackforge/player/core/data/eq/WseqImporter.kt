package dev.trackforge.player.core.data.eq

import dev.trackforge.player.core.model.EqPreset
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one `.wseq` import path (§20 [R20-16], [R20-17]): the EQ presets screen (ACTION_OPEN_DOCUMENT
 * and paste) and the VIEW/SEND handler both land here, so a shared file is accepted only when its
 * envelope validates through [WseqCodec], exactly as a picked one is (BN-163).
 *
 * An accepted preset is added to the library under a fresh id and loaded as the working set (the
 * behaviour the presets screen already had). Input is untrusted: callers read it with
 * [WseqCodec.readCapped] off the main thread and pass the bytes (null = over the cap or unreadable).
 */
@Singleton
class WseqImporter @Inject constructor(
    private val store: EqPresetStore,
    /** §12 R12-15: an import replaces the working EQ, a chain swap (BN-165). */
    private val eqSwaps: EqSwapGeneration = EqSwapGeneration(),
) {
    sealed interface Outcome {
        val message: String

        data class Imported(val preset: EqPreset, val clampedValues: Int) : Outcome {
            override val message: String
                get() = "Imported “${preset.name}”" +
                    if (clampedValues > 0) " ($clampedValues values clamped)" else ""
        }

        data class Rejected(val reason: String) : Outcome {
            override val message: String get() = "Import rejected: $reason"
        }
    }

    suspend fun import(result: WseqCodec.Result): Outcome = when (result) {
        is WseqCodec.Result.Error -> Outcome.Rejected(result.message)
        is WseqCodec.Result.Ok -> {
            val preset = result.preset.copy(id = UUID.randomUUID().toString(), builtIn = false)
            store.upsert(preset)
            eqSwaps.bump()
            store.saveWorking(preset.copy(id = "working"))
            Outcome.Imported(preset, result.warnings.size)
        }
    }

    suspend fun importBytes(bytes: ByteArray?): Outcome = import(classify(bytes))

    companion object {
        /** Other TrackForge interchange formats a VIEW/SEND may carry (§20); not importable here yet. */
        private val OTHER_FORMATS = mapOf(
            "wsbak" to "a backup (.wsbak)",
            "wsmix" to "a mix profile (.wsmix)",
            "wsviz" to "a visualizer preset (.wsviz)",
        )
        private val FORMAT_FIELD = Regex("\"format\"\\s*:\\s*\"([A-Za-z0-9_-]{1,16})\"")

        /**
         * Validates [bytes] as a `.wseq` file. Archives (zip: `.wsbak`/`.wsmix`) and the other JSON
         * interchange formats get a clear "not supported yet" message instead of a parse error.
         */
        fun classify(bytes: ByteArray?): WseqCodec.Result {
            if (bytes == null) {
                return WseqCodec.Result.Error("File is larger than ${WseqCodec.MAX_BYTES / 1024} KB or unreadable")
            }
            if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
                bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
            ) {
                return WseqCodec.Result.Error(
                    "This is an archive (.wsbak or .wsmix). Opening those from another app is not supported yet; " +
                        "only .wseq EQ presets can be imported this way",
                )
            }
            val result = WseqCodec.decode(bytes)
            if (result is WseqCodec.Result.Error) {
                val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8)
                val format = FORMAT_FIELD.find(head)?.groupValues?.get(1)?.lowercase()
                OTHER_FORMATS[format]?.let { what ->
                    return WseqCodec.Result.Error(
                        "This is $what. Opening it from another app is not supported yet; " +
                            "only .wseq EQ presets can be imported this way",
                    )
                }
            }
            return result
        }
    }
}
