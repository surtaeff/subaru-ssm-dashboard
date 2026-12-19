package kg.forester.sg.addons

/**
 * What the app finds on its first start with add-ons, gathered at the very start of Repo.init before anything is
 * written to the settings (Repo.init itself writes the scale and removes the demo flag).
 */
data class InstallSignals(
    /** The first-run setup was finished. */
    val setupDone: Boolean,
    /** Keys in the settings prefs before init. */
    val settingsKeys: Int,
    /** The trips and logs database is there. */
    val dbExists: Boolean,
    /** firstInstallTime < lastUpdateTime: installed over an older version. */
    val updated: Boolean,
)

/** An install the add-ons came to by an update (everything stays on) or a new one (the driver picks a profile). */
enum class InstallKind(val key: String) {
    EXISTING("existing"), NEW("new");

    companion object {
        /** Anything left of an earlier version (Android's own backup restored on a reinstall included) is EXISTING. */
        fun detect(s: InstallSignals): InstallKind =
            if (s.setupDone || s.settingsKeys > 0 || s.dbExists || s.updated) EXISTING else NEW

        fun of(key: String?): InstallKind? = entries.firstOrNull { it.key == key }
    }
}
