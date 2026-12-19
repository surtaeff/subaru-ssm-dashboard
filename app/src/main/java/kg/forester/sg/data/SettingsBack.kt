package kg.forester.sg.data

/**
 * Back on «Настройки» (uxfix #12): out of the settings to the screen the driver came from, from any tab. It used to go
 * to the first tab first, then to Home. Voice, a link or an alert may have opened the settings: then [previous] is
 * whatever was on the screen before. A screen hidden from the menu since, or none known, falls back to [backTo] (Home,
 * or the first of the menu with Home hidden).
 */
object SettingsBack {
    const val SETTINGS = "Settings"

    fun target(previous: String?, visible: List<String>, backTo: String): String =
        previous?.takeIf { it != SETTINGS && it in visible } ?: backTo
}
