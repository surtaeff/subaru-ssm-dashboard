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

    /** Saves [t] over the theme with its id (an edit of it), or as a new one. False when there is no room for a new one. */
    fun save(t: ThemeSpec): Boolean {
        val list = own()
        val i = list.indexOfFirst { it.id == t.id }
        if (i < 0 && list.size >= MAX_OWN) return false
        write(if (i >= 0) list.toMutableList().also { it[i] = t } else list + t)
        return true
    }

    /**
     * Saves [t] as a theme of its own (made, copied or taken from a code): never over another one, an id already taken
     * gets a fresh one. What was saved, or null when there is no room.
     */
    fun saveNew(t: ThemeSpec): ThemeSpec? {
        val list = added(own(), t) ?: return null
        write(list)
        return list.last()
    }

    /** [list] with [t] at its end under an id none of it has; null when [list] is full. */
    fun added(list: List<ThemeSpec>, t: ThemeSpec): List<ThemeSpec>? {
        if (list.size >= MAX_OWN) return null
        val taken = list.mapTo(HashSet()) { it.id }
        return list + if (t.id in taken) t.copy(id = ThemeSpec.freshId(taken)) else t
    }

    /** Takes [id] away; when it was the theme on, the base it was made from goes on in its place. */
    fun delete(id: String) {
        val t = get(id) ?: return
        write(own().filter { it.id != id })
        // its picture in the sheet goes with it
        kg.forester.sg.ui.ThemeThumbs.forget(id)
        if (Repo.settings.uiTheme == id) Repo.settings.uiTheme = t.base
        // «Днём и ночью» named it: its base in its place, Графит at night where the base is light
        DayNightPrefs.get().let { c ->
            if (c.day == id || c.night == id) DayNightPrefs.set(c.copy(
                day = if (c.day == id) t.base else c.day,
                night = if (c.night != id) c.night else if (kg.forester.sg.ui.isDark(kg.forester.sg.ui.Palette.byId(t.base))) t.base else DayNight.DEFAULT_NIGHT,
            ))
        }
    }

    /** A copy under a new id and name «… (копия)», or null with no room. */
    fun duplicate(id: String): ThemeSpec? {
        val t = get(id) ?: return null
        return saveNew(t.copy(id = ThemeSpec.newId(), name = ThemeSpec.cleanName("${t.name} (копия)")))
            // the copy looks the same: its picture too
            ?.also { kg.forester.sg.ui.ThemeThumbs.copy(id, it.id) }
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
