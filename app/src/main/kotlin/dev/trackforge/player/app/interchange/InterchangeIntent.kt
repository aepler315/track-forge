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
