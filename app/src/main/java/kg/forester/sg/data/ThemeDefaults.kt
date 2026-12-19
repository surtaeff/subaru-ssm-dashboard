package kg.forester.sg.data

/**
 * The look an install starts in. beta20 made «Графит» the default, for new installs only: an install that is updated keeps
 * what it had, and with no choice ever made that was «Неон» (the settings' default, which stays).
 */
object ThemeDefaults {
    const val NEW_INSTALL = "graphite"

    /**
     * What to write as the look at this start, or null to leave it: only for an install that was never used — its settings
     * hold nothing at all ([empty]) — and that was installed, not updated: it was put on the unit at the same moment as its
     * last version ([firstInstall] == [lastUpdate]; an update moves the second on). Unknown times (0) leave it too.
     *
     * Settings with anything in them are a driver's, even with no «uiTheme» among them: a beta19 backup restored into a
     * fresh install (Настройки → Резервная копия, or Android's own restore) has none when the look was never changed, and
     * that driver had «Неон».
     */
    fun firstTheme(empty: Boolean, firstInstall: Long, lastUpdate: Long): String? =
        if (empty && firstInstall > 0L && firstInstall == lastUpdate) NEW_INSTALL else null
}
