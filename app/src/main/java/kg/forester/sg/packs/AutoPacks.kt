package kg.forester.sg.packs

import android.content.Context
import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.Addons
import kg.forester.sg.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The packs the app fetches by itself (spec 8.7): the body of the car on the screen, at once on the first start
 * after an update (the driver was just online), 20 s after any other start, when the network comes back, when an
 * add-on is switched on or the body changes, and when a screen that needs a pack opens. Only what is needed now, only
 * up to [AUTO_MAX] bytes unless the driver asked, never while its add-on is off, with pauses after failures. Never deletes.
 */
object AutoPacks {
    const val AUTO_MAX = 8L * 1024 * 1024
    const val FIRST_DELAY_MS = 20_000L

    /** Pauses after 1, 2, 3, 4+ failures in a row. */
    private val BACKOFF = longArrayOf(60_000L, 5 * 60_000L, 30 * 60_000L, 2 * 3600_000L)

    fun backoffMs(failures: Int): Long = if (failures <= 0) 0L else BACKOFF[minOf(failures, BACKOFF.size) - 1]

    /** Whether to fetch a pack now. Pure, for the test. */
    fun due(addonOn: Boolean, present: Boolean, size: Long, byUser: Boolean, failures: Int, lastFailMs: Long, now: Long): Boolean =
        addonOn && !present && (byUser || size <= AUTO_MAX) && (byUser || now - lastFailMs >= backoffMs(failures))

    /**
     * Pure: nothing to fetch for pack [group] in [state]. Any version of a body or a model works; a screen's firmware
     * only as this version's catalog has it (the flasher refuses another), so an older one is fetched again. [byUser]:
     * the driver pressed «Обновить» on an older version: that one is fetched too.
     */
    fun present(group: String, state: PackInstaller.State, bundled: Boolean, byUser: Boolean = false): Boolean =
        if (group == UsbFirmware.GROUP || (byUser && state == PackInstaller.State.OUTDATED))
            state == PackInstaller.State.INSTALLED || (state == PackInstaller.State.MISSING && bundled)
        else state != PackInstaller.State.MISSING || bundled

    /** The body pack of 3D model [model] ("SH" → car_sh); null for the two built into the APK. */
    fun bodyPack(model: String): String? =
        if (model == "SG" || model == kg.forester.sg.ui.CAR3D_UNKNOWN || kg.forester.sg.ui.CarModels3d.none { it.first == model }) null
        else "car_" + model.lowercase()

    private val failures = HashMap<String, Pair<Int, Long>>()

    /** Fetch [id] if it is due; [byUser] skips the size limit and the pause. */
    fun want(ctx: Context, id: String, byUser: Boolean = false) {
        val p = PackManager.catalog(ctx)[id] ?: return
        val (n, at) = synchronized(failures) { failures[id] ?: (0 to 0L) }
        val present = present(p.group, PackManager.state(ctx, id), PackFs.bundled(ctx, p), byUser)
        if (!due(Addons.isOn(p.addon), present, p.size, byUser, n, at, System.currentTimeMillis())) return
        if (PackManager.jobs.value[id]?.running == true) return
        PackManager.install(ctx, id, byUser) { ok ->
            synchronized(failures) { if (ok) failures.remove(id) else failures[id] = (n + 1) to System.currentTimeMillis() }
        }
    }

    /** The firmware of the colour screens set up (a board chosen): small, and then flashing needs no internet. Pure. */
    fun firmwareFor(models: Collection<String>): List<String> =
        models.mapNotNull { kg.forester.sg.data.ScreenModel.of(it) }.distinct().flatMap { UsbFirmware.packIds(it) }

    /** What the screen needs now: the body of the car shown; the firmware of the colour screens chosen. */
    fun neededNow(): List<String> {
        val fw = if (Addons.isOn(AddonCatalog.USB_SCREEN)) firmwareFor(kg.forester.sg.data.UsbScreen.screens.value.values.map { it.model }) else emptyList()
        if (!Addons.isOn(AddonCatalog.CAR3D)) return fw
        val s = Repo.settings
        val shown = kg.forester.sg.ui.car3dShown(Repo.car3d.value, s.car3dCustom, kg.forester.sg.data.CarKind.other.value, Repo.demoOn.value)
        return listOfNotNull(bodyPack(shown)) + fw
    }

    /**
     * The rendered engine of this car («Мониторинг»): fetched with the body, not only once its screen is open, or a unit
     * that is online now and then shows the one made of boxes (TG, 2026-12-22).
     */
    private fun engineNow(ctx: Context): String? =
        if (!Addons.isOn(AddonCatalog.CAR3D) || kg.forester.sg.data.CarKind.other.value) null
        else runCatching { kg.forester.sg.ui.enginePack(kg.forester.sg.ssm.EngineId.detect(ctx)) }.getOrNull()

    private fun check(ctx: Context) = (neededNow() + listOfNotNull(engineNow(ctx))).forEach { want(ctx, it) }

    /** Started by the service. [firstAfterUpdate]: right away, not after 20 s. */
    fun start(ctx: Context, scope: CoroutineScope) {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences("addons", Context.MODE_PRIVATE)
        @Suppress("DEPRECATION") val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionCode }.getOrDefault(0)
        val first = prefs.getInt("packsAt", 0) != version
        PackManager.cleanup(app)
        scope.launch(Dispatchers.Default) {
            if (!first) delay(FIRST_DELAY_MS)
            prefs.edit().putInt("packsAt", version).apply()
            // and again whenever the add-ons or the car change
            combine(Addons.state, Repo.car3d, kg.forester.sg.data.CarKind.other, kg.forester.sg.data.UsbScreen.screens) { a, c, o, sc ->
                listOf(a.on, c, o, sc.values.map { it.model }.toSet())
            }.distinctUntilChanged().collect { check(app) }
        }
        // the network back: a quiet second try. Given back with the service's scope: a callback per service start was
        // never let go, and Android allows an app 100 of them in all (Speech's own among them)
        runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val req = android.net.NetworkRequest.Builder().addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) { scope.launch { delay(3000); check(app) } }
            }
            cm.registerNetworkCallback(req, cb)
            scope.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { runCatching { cm.unregisterNetworkCallback(cb) } }
        }
    }
}
