package dev.trackforge.player.core.model

/** Whether a matched [Variant]'s file was found on the last scan (§4/§10 missing-variant fallback). */
enum class VariantStatus {
    OK,
    MISSING,
}
