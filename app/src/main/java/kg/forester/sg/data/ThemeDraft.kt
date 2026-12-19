package kg.forester.sg.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * The theme being edited in «Конструктор темы», kept in the settings while it has changes: a head unit sleeps with the
 * ignition and Android may take the process with it, and the next start offers to go on (design-v2 B3; review #20).
 * Gone on «Сохранить», on leaving without saving and on «Отбросить».
 */
data class ThemeDraft(
    /** The theme as the editor has it now. */
    val spec: ThemeSpec,
    /** The name as typed: [spec] has it only once saved. */
    val name: String,
    val isNew: Boolean,
    /** The theme as the editor was opened on: what «есть изменения» and «Сбросить» go by. */
    val start: ThemeSpec,
    /** What was on before: the look's id and the screens' looks, put back on leaving without saving. */
    val before: String,
    val beforeLooks: Map<String, BoardLook>,
    val savedAt: Long,
) {
    fun format(): String = JSONObject().apply {
        put("v", VERSION)
        put("t", spec.toJson())
        put("n", name)
        put("new", isNew)
        put("s", start.toJson())
        put("b", before)
        put("bl", JSONObject().apply { beforeLooks.forEach { (k, l) -> put(k, l.format()) } })
        put("at", savedAt)
    }.toString()

    /**
     * The screens to put back as they were before the editor, out of [current]: those that still show the draft's look (a
     * picture picked in «Фон» is kept by the usual way, the rest only while the editor is open). One the driver has
     * changed since is theirs and stays.
     */
    fun looksToRestore(current: Map<String, BoardLook>): Map<String, BoardLook> =
        beforeLooks.filter { (b, was) -> val now = current[b] ?: BoardLook(); now != was && now == spec.looks[b] }

    companion object {
        const val VERSION = 1
        /** A draft left longer than this is let go: a fortnight away from it is an answer. */
        const val MAX_AGE_MS = 14L * 24 * 3600 * 1000

        /** Back from text; null for none, a broken one, or one older than [MAX_AGE_MS] at [now]. */
        fun parse(s: String?, now: Long = System.currentTimeMillis()): ThemeDraft? {
            if (s.isNullOrBlank()) return null
            val o = runCatching { JSONObject(s) }.getOrNull() ?: return null
            val spec = o.optJSONObject("t")?.let(ThemeSpec::fromJson) ?: return null
            val start = o.optJSONObject("s")?.let(ThemeSpec::fromJson) ?: spec
            val at = o.optLong("at", 0L)
            if (at <= 0L || now - at > MAX_AGE_MS) return null
            val looks = o.optJSONObject("bl")?.let { l ->
                l.keys().asSequence().filter { it in LOOK_BOARDS }.associateWith { BoardLook.parse(l.optString(it)) }
            } ?: emptyMap()
            return ThemeDraft(
                spec, ThemeSpec.cleanName(o.optString("n", spec.name)), o.optBoolean("new", true), start,
                o.optString("b", ""), looks, at,
            )
        }
    }
}

/** The draft in the settings, [KEY]; [flow] for what offers it. */
object ThemeDrafts {
    const val KEY = "theme.draft"

    private val state = MutableStateFlow<ThemeDraft?>(null)
    @Volatile private var loaded = false

    fun flow(): StateFlow<ThemeDraft?> {
        if (!loaded) synchronized(this) {
            if (!loaded) { state.value = runCatching { ThemeDraft.parse(Repo.settings.text(KEY)) }.getOrNull(); loaded = true }
        }
        return state
    }

    fun get(): ThemeDraft? = flow().value

    fun write(d: ThemeDraft) {
        loaded = true
        state.value = d
        Repo.settings.setText(KEY, d.format())
    }

    fun clear() {
        loaded = true
        if (state.value == null && Repo.settings.text(KEY).isEmpty()) return
        state.value = null
        Repo.settings.setText(KEY, "")
    }

    /** Lets the draft go: the screens it left its looks on get theirs back. */
    fun discard() {
        val d = get() ?: return clear()
        d.looksToRestore(BoardLooks.flow().value).forEach { (b, l) -> BoardLooks.set(b, l) }
        clear()
    }
}
