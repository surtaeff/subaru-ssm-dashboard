package kg.forester.sg.data

/**
 * The look an install starts in. beta20 made «Графит» the default, for new installs only: an install that is updated keeps
 * what it had, and with no choice ever made that was «Неон» (the settings' default, which stays).
 */
object ThemeDefaults {
    const val NEW_INSTALL = "graphite"

    /**
     * What to write as the look at this start, or null to leave it: only when none was ever stored ([stored]) and the app
     * was installed, not updated, i.e. it was put on the unit at the same moment as its last version ([firstInstall] ==
     * [lastUpdate]; an update moves the second on). Unknown times (0) leave it too.
     */
    fun firstTheme(stored: Boolean, firstInstall: Long, lastUpdate: Long): String? =
        if (!stored && firstInstall > 0L && firstInstall == lastUpdate) NEW_INSTALL else null
}
