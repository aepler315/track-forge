package dev.trackforge.player.app.interchange

/**
 * Pure routing for the §20 [R20-16] / [R20-22] VIEW/SEND entry point (BN-163), kept free of Android
 * types so it is JVM-tested. ACTION_VIEW carries the document in `data`; ACTION_SEND carries it in
 * EXTRA_STREAM (some senders only fill ClipData). Only content:// is read: file:// would need
 * storage permissions, and anything else is not a document.
 */
object InterchangeIntent {
    const val ACTION_VIEW = "android.intent.action.VIEW"
    const val ACTION_SEND = "android.intent.action.SEND"

    sealed interface Source {
        data class Document(val uri: String) : Source
        data class Invalid(val message: String) : Source
    }

    fun source(action: String?, data: String?, stream: String?, clip: String?): Source {
        val uri = when (action) {
            ACTION_VIEW -> data
            ACTION_SEND -> stream ?: clip
            else -> return Source.Invalid("Nothing to import")
        }
        if (uri.isNullOrBlank()) return Source.Invalid("The other app did not include a file")
        val scheme = uri.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (scheme != "content") {
            return Source.Invalid("Only files shared through a document provider can be imported")
        }
        return Source.Document(uri)
    }
}

/**
 * Screen states of the VIEW/SEND handler. A shared file is validated first and only applied after
 * the user confirms ([Confirm]), because importing replaces the working EQ: an exported entry point
 * must never overwrite it on another app's say-so (BN-163).
 */
sealed interface ImportUi {
    data object Working : ImportUi

    /** The file validated; nothing is written until the user taps Import. */
    data class Confirm(val result: dev.trackforge.player.core.data.eq.WseqCodec.Result.Ok) : ImportUi {
        val presetName: String get() = result.preset.name
        val bandCount: Int get() = result.preset.bands.size
        val clampedValues: Int get() = result.warnings.size
    }

    data class Done(val imported: Boolean, val message: String) : ImportUi

    companion object {
        /** State after reading and validating a shared file: a valid one waits for confirmation. */
        fun afterValidation(result: dev.trackforge.player.core.data.eq.WseqCodec.Result): ImportUi = when (result) {
            is dev.trackforge.player.core.data.eq.WseqCodec.Result.Ok -> Confirm(result)
            is dev.trackforge.player.core.data.eq.WseqCodec.Result.Error -> Done(false, "Import rejected: ${result.message}")
        }
    }
}
