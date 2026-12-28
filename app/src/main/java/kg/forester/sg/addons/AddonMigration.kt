package kg.forester.sg.addons

/**
 * The first start with add-ons, once, and the ids a later version adds. Reads the old «Функции» switches and nothing
 * else; writes only the addons file (the caller saves [Result.state] when [Result.save]).
 */
object AddonMigration {
    const val AFTER_UPDATE = "после обновления"
    const val AFTER_SETUP = "после первой настройки"

    class Result(val state: AddonState, val save: Boolean, val log: String)

    /**
     * [saved] is what the addons file holds (null: nothing yet), [kind] is asked only then. [legacy] reads an old
     * switch "f_<key>" (true when never set).
     */
    fun run(
        saved: AddonState?, reg: AddonRegistry, kind: () -> InstallKind, legacy: (String) -> Boolean, now: Long, versionCode: Int,
    ): Result {
        if (saved != null) {
            val fresh = reg.ids.filter { it !in saved.known }
            if (fresh.isEmpty()) return Result(saved, false, "addons: on=${sorted(reg, saved.on)} kind=${saved.kind.key}")
            // a later version's add-on: on where an existing function moved into it
            val add = reg.all.filter { it.id in fresh && it.defaultForExisting }.map { it.id }
            val s = saved.copy(on = saved.on + add, known = saved.known + fresh)
            return Result(s, true, "addons: new ids $fresh, on ${add}; on=${sorted(reg, s.on)} kind=${s.kind.key}")
        }
        return when (kind()) {
            InstallKind.EXISTING -> {
                // exactly what was on the screen: everything, but a screen the driver had switched off in «Функции» and
                // the add-ons that are new functions
                val on = reg.all.filter { a -> a.defaultForExisting && (a.legacyKey?.let(legacy) ?: true) }.map { it.id }.toSet()
                val s = AddonState(
                    InstallKind.EXISTING, on, reg.ids.toSet(), AddonUndo().push(AddonSnapshot(now, on, AFTER_UPDATE, base = true)),
                    seen = false, profilePending = false, migratedAt = versionCode,
                )
                Result(s, true, "addons: migrated existing install, on=${sorted(reg, on)}")
            }
            InstallKind.NEW -> {
                val on = reg.profile(AddonProfile.STANDARD)
                val s = AddonState(InstallKind.NEW, on, reg.ids.toSet(), AddonUndo(), seen = false, profilePending = true, migratedAt = versionCode)
                Result(s, true, "addons: new install, standard until the first run's choice")
            }
        }
    }

    private fun sorted(reg: AddonRegistry, on: Set<String>) = reg.ids.filter { it in on }
}
