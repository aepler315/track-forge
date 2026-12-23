package dev.trackforge.player.core.common

import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import android.icu.util.ULocale
import java.util.Locale

/**
 * [CollationKeyer] on the platform ICU collator for [locale], numeric ordering on, default
 * (tertiary) strength: accents and case only break ties between otherwise equal strings
 * [R7-13], [R18.11-03]. A collator is not thread-safe, so [key] is synchronized.
 */
class IcuCollationKeyer(val locale: Locale = Locale.getDefault()) : CollationKeyer {

    private val collator: Collator = Collator.getInstance(ULocale.forLocale(locale)).also {
        (it as? RuleBasedCollator)?.numericCollation = true
    }

    @Synchronized
    override fun key(text: String): ByteArray = collator.getCollationKey(text).toByteArray()
}
