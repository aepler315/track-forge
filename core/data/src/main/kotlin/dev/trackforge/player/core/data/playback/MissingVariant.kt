package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.model.Variant
import dev.trackforge.player.core.model.VariantMode
import dev.trackforge.player.core.model.VariantStatus
import dev.trackforge.player.core.model.VariantType

/**
 * §10 / §19.2 missing-variant behavior: fall back to Main (default) or auto-skip the song.
 */
object MissingVariant {
    const val FALLBACK_MAIN = "fallback_main"
    const val SKIP = "skip"

    fun isSkip(raw: String): Boolean = raw == SKIP

    fun hasRequestedVariant(
        mode: VariantMode,
        hasInstrumental: Boolean,
        hasStems: Boolean,
    ): Boolean = when (mode) {
        VariantMode.MAIN -> true
        VariantMode.INST -> hasInstrumental
        VariantMode.STEMS -> hasStems
    }

    fun presentInstrumentalUri(variants: List<Variant>): String? =
        variants.firstOrNull {
            it.type == VariantType.INSTRUMENTAL && it.status != VariantStatus.MISSING
        }?.docUri

    /**
     * Index to play. When [skip] is off, returns [from]. When on, walks forward (wrapping if
     * [repeatQueue]) until a song has the requested variant. Null means none — caller plays Main.
     */
    fun playableIndex(
        size: Int,
        from: Int,
        skip: Boolean,
        hasVariantAt: (Int) -> Boolean,
        repeatQueue: Boolean,
    ): Int? {
        if (size <= 0 || from !in 0 until size) return null
        if (!skip || hasVariantAt(from)) return from
        var i = from
        repeat(size - 1) {
            i += 1
            if (i >= size) {
                if (!repeatQueue) return null
                i = 0
            }
            if (hasVariantAt(i)) return i
        }
        return null
    }
}
