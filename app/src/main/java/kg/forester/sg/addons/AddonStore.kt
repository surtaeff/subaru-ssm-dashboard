package kg.forester.sg.addons

/** The few calls the store needs from SharedPreferences, so the JVM tests give it a map. */
interface AddonPrefs {
    fun all(): Map<String, Any?>
    /** All of [values] in one commit; a null value removes the key. */
    fun write(values: Map<String, Any?>)
    /** The same, on the disk before it returns (the first start's migration, see [AddonStore.save]). */
    fun writeNow(values: Map<String, Any?>) = write(values)
}

/** In memory: the tests, and the fallback when the file can't be opened. */
class MemoryAddonPrefs(initial: Map<String, Any?> = emptyMap()) : AddonPrefs {
    val map = LinkedHashMap(initial)
    /** How many writes had to be on the disk at once ([writeNow]). */
    var durable = 0
    override fun writeNow(values: Map<String, Any?>) { durable++; write(values) }
    override fun all(): Map<String, Any?> = LinkedHashMap(map)
    override fun write(values: Map<String, Any?>) {
        values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
    }
}

/** The saved state of the add-ons (prefs file "addons", see spec 5.1). */
data class AddonState(
    val kind: InstallKind,
    val on: Set<String>,
    /** Ids this install has seen: an id of a later version that isn't here gets its defaultForExisting. */
    val known: Set<String>,
    val undo: AddonUndo,
    /** The «Дополнения» tab was opened: its «Новое» mark is gone. */
    val seen: Boolean,
    /** A new install that hasn't picked its profile on the first run yet. */
    val profilePending: Boolean,
    val migratedAt: Int,
) {
    companion object {
        /** Before Repo.init and when the file can't be read: everything on, as was before add-ons. */
        fun allOn(reg: AddonRegistry) =
            AddonState(InstallKind.EXISTING, reg.ids.toSet(), reg.ids.toSet(), AddonUndo(), seen = true, profilePending = false, migratedAt = 0)
    }
}

class AddonStore(private val prefs: AddonPrefs, private val reg: AddonRegistry) {

    /** The saved state; null if nothing is saved yet (or the file lost its schema): migrate. */
    fun load(): AddonState? {
        val m = prefs.all()
        if ((m[SCHEMA] as? Number)?.toInt() == null && m[SCHEMA]?.toString()?.toIntOrNull() == null) return null
        val kind = InstallKind.of(m[KIND] as? String) ?: InstallKind.EXISTING
        val on = m[ON] as? String ?: return null
        return AddonState(
            kind, AddonCsv.parse(on), AddonCsv.parse(m[KNOWN] as? String), AddonUndo.parse(m[UNDO] as? String),
            seen = m[SEEN] as? Boolean ?: false, profilePending = m[PROFILE_PENDING] as? Boolean ?: false,
            migratedAt = (m[MIGRATED_AT] as? Number)?.toInt() ?: 0,
        )
    }

    /**
     * [now]: on the disk before this returns. The migration's save is: written in the background and lost to a death
     * of the process right after, a NEW install's next start would find the settings its first start wrote, take
     * itself for an update (EXISTING) and never ask for its profile.
     */
    fun save(s: AddonState, now: Boolean = false) = mapOf(
        SCHEMA to 1, KIND to s.kind.key, ON to AddonCsv.format(s.on, reg), KNOWN to AddonCsv.format(s.known, reg),
        UNDO to s.undo.toJson(), SEEN to s.seen, PROFILE_PENDING to s.profilePending, MIGRATED_AT to s.migratedAt,
    ).let { if (now) prefs.writeNow(it) else prefs.write(it) }

    companion object {
        const val FILE = "addons"
        const val SCHEMA = "schema"
        const val KIND = "kind"
        const val ON = "on"
        const val KNOWN = "known"
        const val UNDO = "undo"
        const val SEEN = "seen"
        const val PROFILE_PENDING = "profilePending"
        const val MIGRATED_AT = "migratedAt"
    }
}
