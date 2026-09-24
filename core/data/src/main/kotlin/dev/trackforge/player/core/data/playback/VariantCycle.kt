package dev.trackforge.player.core.data.playback

import dev.trackforge.player.core.model.VariantMode

/** Next variant for notification / widget "variant cycle" (§18.7). Skips missing modes. */
object VariantCycle {
    fun next(current: VariantMode, hasInstrumental: Boolean, hasStems: Boolean): VariantMode {
        val order = buildList {
            add(VariantMode.MAIN)
            if (hasInstrumental) add(VariantMode.INST)
            if (hasStems) add(VariantMode.STEMS)
        }
        val index = order.indexOf(current)
        return order[(index + 1).mod(order.size)]
    }
}
