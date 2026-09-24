package dev.trackforge.player.core.common

/** Display names for loops and markers (§11 / §18.5). */
object PracticeName {

    const val MAX_LENGTH = 80

    fun normalize(raw: String, fallback: String): String {
        val trimmed = raw.trim().replace('\n', ' ').replace('\r', ' ')
        val collapsed = trimmed.replace(Regex(" +"), " ")
        val cut = collapsed.take(MAX_LENGTH)
        return cut.ifBlank { fallback.trim().ifBlank { "Untitled" }.take(MAX_LENGTH) }
    }
}
