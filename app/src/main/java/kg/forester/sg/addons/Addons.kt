package kg.forester.sg.addons

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.StateFlow

/** SharedPreferences under the store: every write is one edit, so the file holds a whole state or the one before. */
class SharedAddonPrefs(private val p: SharedPreferences) : AddonPrefs {
    override fun all(): Map<String, Any?> = p.all
    override fun write(values: Map<String, Any?>) = edit(values).apply()
    override fun writeNow(values: Map<String, Any?>) { edit(values).commit() }

    private fun edit(values: Map<String, Any?>): SharedPreferences.Editor {
        val e = p.edit()
        values.forEach { (k, v) ->
            when (v) {
                null -> e.remove(k)
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                else -> e.putString(k, v.toString())
            }
        }
        return e
    }
}

/**
 * The app's add-ons (Настройки → «Дополнения»). Everything is on until [init] has read the file, and when it can't be
 * read: an install that had everything never loses a screen to a broken file.
 */
object Addons {
    val reg: AddonRegistry = AddonCatalog.registry
    private val c = AddonController(reg)

    val controller: AddonController get() = c
    val state: StateFlow<AddonState> get() = c.state
    val on: Set<String> get() = c.on
    fun isOn(id: String): Boolean = c.isOn(id)
    /** Whether a card may be drawn: a core card always, an add-on's while it is on. */
    fun cardAllowed(card: String): Boolean = c.cardAllowed(card)
    fun screenAllowed(screen: String): Boolean = AddonScreens.allowed(reg, c.on, screen)
    /** See [AddonController.naturalVoices]. */
    fun naturalVoices(): Boolean = c.naturalVoices()

    /** Called after every change: Repo bumps featureVersion and so on (set by [init]). */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(AddonState) -> Unit>()
    fun listen(l: (AddonState) -> Unit) { listeners += l }

    /**
     * What tells an update from a new install, read at the very start of Repo.init before anything is written to the
     * settings or the database is opened.
     */
    fun signals(ctx: Context): InstallSignals {
        val settings = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val updated = runCatching {
            @Suppress("DEPRECATION") val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            pi.firstInstallTime < pi.lastUpdateTime
        }.getOrDefault(false)
        return InstallSignals(
            setupDone = settings.getBoolean("setupDone", false),
            settingsKeys = runCatching { settings.all.size }.getOrDefault(0),
            dbExists = ctx.getDatabasePath("forester.db").exists(),
            updated = updated,
        )
    }

    private var started = false

    /** Load or migrate the state, once per process. [signals] were taken before Repo.init wrote anything. */
    @Synchronized
    fun init(ctx: Context, signals: InstallSignals, log: (String) -> Unit) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        c.log = log
        val version = runCatching {
            @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, 0).versionCode
        }.getOrDefault(0)
        val store = runCatching { AddonStore(SharedAddonPrefs(app.getSharedPreferences(AddonStore.FILE, Context.MODE_PRIVATE)), reg) }
            .getOrElse { AddonStore(MemoryAddonPrefs(), reg) }
        c.start(store, { InstallKind.detect(signals) }, { key -> settings.getBoolean("f_$key", true) }, version)
        c.onChange = { s -> listeners.forEach { l -> runCatching { l(s) } } }
        // «SensorBox» switched off: written down before its loop stops, for a start after a crash (see BoxRelease)
        BoxRelease.init(app, c.isOn(AddonCatalog.SENSORBOX), log)
        listen { s -> BoxRelease.changed(AddonCatalog.SENSORBOX in s.on) }
        // the player, the radio's music link and the notification listener: off in the system while their add-ons are
        // (a binder call each, off the main thread; a component already as wanted is left alone)
        val components = java.util.concurrent.Executors.newSingleThreadExecutor()
        components.execute { ComponentSwitch.sync(app, c.on, log, reconcile = true) }
        listen { s -> components.execute { ComponentSwitch.sync(app, s.on, log) } }
    }

    /** The backup restore of a copy without the addons file: forget the choice, so the next start migrates again. */
    fun forget(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(AddonStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }
}
