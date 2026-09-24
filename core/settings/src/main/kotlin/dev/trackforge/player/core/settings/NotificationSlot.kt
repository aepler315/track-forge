package dev.trackforge.player.core.settings

/**
 * §18.7 / §19.8 notification custom slots. Values MUST match the registry dropdowns
 * `ui.notificationSlot1` / `ui.notificationSlot2`.
 */
object NotificationSlot {
    const val JUMP_BACK = "jump_back"
    const val FAVORITE = "favorite"
    const val VARIANT_CYCLE = "variant_cycle"
    const val NONE = "none"

    val ALL = listOf(JUMP_BACK, FAVORITE, VARIANT_CYCLE, NONE)

    fun parse(raw: String, default: String): String {
        val fallback = if (default in ALL) default else JUMP_BACK
        val value = raw.ifBlank { fallback }
        return if (value in ALL) value else fallback
    }

    /** Ordered custom actions, omitting [NONE]. */
    fun actions(slot1: String, slot2: String): List<String> =
        listOf(parse(slot1, JUMP_BACK), parse(slot2, FAVORITE)).filter { it != NONE }
}
