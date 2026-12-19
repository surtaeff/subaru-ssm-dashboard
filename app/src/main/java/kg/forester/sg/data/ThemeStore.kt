package kg.forester.sg.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray

/**
 * The driver's own themes (at most [MAX_OWN]), kept in the settings as one JSON array under [KEY]. Which theme is on stays
 * the setting it always was, «uiTheme»: a built-in look's id, or an own theme's «t…» id. An install that never made one has
 * nothing new stored, so its settings load as before.
 */
object ThemeStore {
    const val KEY = "theme.own"
    const val MAX_OWN = 20

    private val state = MutableStateFlow<List<ThemeSpec>>(emptyList())
    @Volatile private var loaded = false

    /** The list, as text in the settings → themes; what isn't a theme is passed by. */
    fun parseList(s: String?): List<ThemeSpec> {
        if (s.isNullOrBlank()) return emptyList()
        val a = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(ThemeSpec::fromJson) }
            .distinctBy { it.id }.take(MAX_OWN)
    }

    fun formatList(list: List<ThemeSpec>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

    private fun load() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            state.value = runCatching { parseList(Repo.settings.text(KEY)) }.getOrDefault(emptyList())
            loaded = true
        }
    }

    fun flow(): StateFlow<List<ThemeSpec>> { load(); return state }

    fun own(): List<ThemeSpec> { load(); return state.value }

    fun get(id: String?): ThemeSpec? = if (ThemeSpec.isOwnId(id)) own().firstOrNull { it.id == id } else null

    private fun write(list: List<ThemeSpec>) {
        state.value = list
        Repo.settings.setText(KEY, formatList(list))
    }

    /** Saves [t] (a new one, or over the one with its id). False when there is no room for a new one. */
    fun save(t: ThemeSpec): Boolean {
        val list = own()
        val i = list.indexOfFirst { it.id == t.id }
        if (i < 0 && list.size >= MAX_OWN) return false
        write(if (i >= 0) list.toMutableList().also { it[i] = t } else list + t)
        return true
    }

    /** Takes [id] away; when it was the theme on, the base it was made from goes on in its place. */
    fun delete(id: String) {
        val t = get(id) ?: return
        write(own().filter { it.id != id })
        if (Repo.settings.uiTheme == id) Repo.settings.uiTheme = t.base
    }

    /** A copy under a new id and name «… (копия)», or null with no room. */
    fun duplicate(id: String): ThemeSpec? {
        val t = get(id) ?: return null
        val copy = t.copy(id = ThemeSpec.newId(), name = ThemeSpec.cleanName("${t.name} (копия)"))
        return if (save(copy)) copy else null
    }

    /**
     * Puts [t] on: its looks on the screens (what «Оформление» shows, and what a preset's undo comes back to), then the theme
     * itself. A theme with no looks leaves the screens as they are.
     */
    fun apply(t: ThemeSpec) {
        t.looks.forEach { (board, look) -> BoardLooks.set(board, look) }
        Repo.settings.uiTheme = t.id
    }
}
