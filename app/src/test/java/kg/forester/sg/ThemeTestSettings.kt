package kg.forester.sg

import android.content.SharedPreferences
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.DayNightPrefs
import kg.forester.sg.data.Repo
import kg.forester.sg.data.Settings
import kg.forester.sg.data.ThemeDrafts
import kg.forester.sg.data.ThemeStore
import kg.forester.sg.ui.C
import kg.forester.sg.ui.DayNightLive
import kg.forester.sg.ui.ThemeEditor

/** SharedPreferences over a map: the real Settings, ThemeStore, ThemeDrafts, DayNightPrefs and BoardLooks run on it. */
class MapPrefs : SharedPreferences {
    val m = HashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(m)
    override fun getString(key: String, defValue: String?): String? = m[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = m[key] as? MutableSet<String> ?: defValues
    override fun getInt(key: String, defValue: Int): Int = m[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = m[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = m[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = m[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = key in m
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        val put = HashMap<String, Any?>()
        val gone = HashSet<String>()
        var clear = false
        override fun putString(key: String, value: String?) = apply { put[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { put[key] = values?.toMutableSet() }
        override fun putInt(key: String, value: Int) = apply { put[key] = value }
        override fun putLong(key: String, value: Long) = apply { put[key] = value }
        override fun putFloat(key: String, value: Float) = apply { put[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { put[key] = value }
        override fun remove(key: String) = apply { gone += key }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            if (clear) m.clear()
            gone.forEach { m.remove(it) }
            put.forEach { (k, v) -> if (v == null) m.remove(k) else m[k] = v }
            return true
        }
        override fun apply() { commit() }
    }
}

/**
 * The theme stores over [MapPrefs], as after a start: [fresh] for a new set, [restart] for the same set read again (the
 * process gone and back). [done] leaves Repo.settings unset for the other tests, as it was.
 */
object ThemeTestSettings {
    lateinit var prefs: MapPrefs

    fun fresh() {
        prefs = MapPrefs()
        restart()
        ThemeEditor.cancelOpen()
        if (ThemeEditor.session != null) ThemeEditor.cancel()
        DayNightLive.phase = null
        C.nightDim = false
    }

    /** The settings kept, everything held in memory read again from them: a process death. */
    fun restart() {
        Repo.settings = Settings.over(prefs)
        listOf(ThemeStore, ThemeDrafts, DayNightPrefs, BoardLooks).forEach { o ->
            val f = o.javaClass.getDeclaredField("loaded")
            f.isAccessible = true
            f.setBoolean(if (java.lang.reflect.Modifier.isStatic(f.modifiers)) null else o, false)
        }
    }

    fun done() {
        if (ThemeEditor.session != null) ThemeEditor.cancel()
        ThemeEditor.cancelOpen()
        DayNightLive.phase = null
        val f = Repo::class.java.getDeclaredField("settings")
        f.isAccessible = true
        f.set(null, null)
    }
}
