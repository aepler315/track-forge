package dev.trackforge.player.core.model

/**
 * Plan v1.1 §4 `roots.availability`: whether the root's SAF tree could be enumerated on the
 * last attempt. A root that is not [OK] is meant to be skipped by the scanner without marking
 * its songs missing (§5). Stored by name; new values are append-only.
 */
enum class RootAvailability {
    OK,
    PERMISSION_LOST,
    UNMOUNTED,
}
