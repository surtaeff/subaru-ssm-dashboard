package kg.forester.sg.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ssm.toHex
import org.json.JSONObject

/** One tyre: pressure (bar), temperature (°C, null: not sent), sensor battery (%), when it was heard ([kg.forester.sg.data.Mono]'s clock). */
data class TyreReading(val sensor: String, val bar: Float, val tempC: Float?, val battery: Int, val timeMs: Long, val leak: Boolean = false,
                       /** At 0 bar and never seen with more: a sensor off the wheel, not a flat tyre. */
                       val idle: Boolean = false) {
    /** Still worth showing: heard in the last 20 minutes, or bad news, which age doesn't make better. */
    fun stands(now: Long, minBar: Float): Boolean = now - timeMs < STALE_MS || (!idle && (leak || bar < minBar))

    /** Minutes since it was heard. */
    fun age(now: Long): Long = ((now - timeMs) / 60_000L).coerceAtLeast(0L)

    companion object { const val STALE_MS = 20 * 60_000L }
}

/**
 * Bluetooth LE tyre pressure sensors, the common cheap valve-cap / in-wheel kind sold as "BLE TPMS" (they show up as
 * "TPMS1_xxxxxx"…"TPMS4_xxxxxx" and send manufacturer data 00 01 | 80…83 + 5-byte id | pressure Pa (int32 LE) |
 * temperature 0.01 °C (int32 LE) | battery % | alarm). The first byte after the company id gives the wheel
 * (80 = front left … 83 = rear right) unless the user moved a sensor; whose sensors they are, [TyreWheels] tells. Other
 * sensors are logged for later support.
 */
object Tpms {
    val WHEELS = TyreWheels.WHEELS
    val NAMES = mapOf("FL" to "Переднее левое", "FR" to "Переднее правое", "RL" to "Заднее левое", "RR" to "Заднее правое")
    private var cb: ScanCallback? = null
    private val unknown = HashSet<String>()
    private val history = HashMap<String, ArrayDeque<Pair<Long, Float>>>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var app: Context? = null
    /** Failed starts in a row, for the pause before the next try ([RETRY_MS]). */
    private var fails = 0
    private var retry: Runnable? = null
    /** Bluetooth devices heard since the scan began, and those of them named TPMS: the log's line after a minute. */
    private val heard = HashSet<String>()
    private val heardTpms = HashSet<String>()
    @Volatile private var heardSaid = false

    /** What the search is doing, for the Tyres tab: empty while it listens and nothing is wrong. */
    val status = kotlinx.coroutines.flow.MutableStateFlow("")

    /** Pauses before the next start after a failed one: the unit's Bluetooth is often not up yet right after boot. */
    internal val RETRY_MS = longArrayOf(10_000L, 30_000L, 60_000L, 5 * 60_000L)

    internal fun retryDelay(fails: Int): Long = RETRY_MS[(fails - 1).coerceIn(0, RETRY_MS.size - 1)]

    fun permitted(ctx: Context) = if (Build.VERSION.SDK_INT >= 31)
        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
    else ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts listening, on the main thread. A scan that fails (DMHB8RKL's NWD unit, beta16: «TPMS scan failed 3» a
     * second after boot, the Bluetooth stack not up yet) is tried again after a pause, and the switch in the settings
     * starts it over; before, a failed scan stayed «on» and nothing was heard until the app restarted.
     */
    fun start(ctx: Context) {
        app = ctx.applicationContext
        main.post { begin() }
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        val ctx = app ?: return
        if (cb != null || !Repo.settings.tpms || !kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.TPMS) || !permitted(ctx)) return
        retry?.let { main.removeCallbacks(it) }; retry = null
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null) {
            if (status.value != NO_BT) SsmTrace.log("TPMS: no Bluetooth on this unit")
            status.value = NO_BT
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null || !adapter.isEnabled) {
            failed("Bluetooth is off (state ${adapter.state})", "Bluetooth выключен, жду…")
            return
        }
        val c = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
            override fun onScanFailed(errorCode: Int) {
                main.post {
                    if (cb !== this) return@post
                    cb = null
                    // 1 is «already started»: the scan is on after all
                    if (errorCode == SCAN_FAILED_ALREADY_STARTED) { cb = this; return@post }
                    runCatching { scanner.stopScan(this) }
                    failed("scan failed $errorCode", "поиск не запустился (ошибка $errorCode), пробую снова…")
                }
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        runCatching { scanner.startScan(null, settings, c) }
            .onSuccess {
                cb = c
                heard.clear(); heardTpms.clear(); heardSaid = false
                if (fails > 0) SsmTrace.log("TPMS: scan started after $fails failed tries")
                fails = 0
                status.value = ""
                main.removeCallbacks(sweeper)
                main.postDelayed(sweeper, 60_000L)
                main.postDelayed({
                    if (cb === c && !heardSaid) {
                        heardSaid = true
                        SsmTrace.log("TPMS: a minute of scan heard ${heard.size} Bluetooth devices, ${heardTpms.size} named TPMS")
                    }
                }, 60_000L)
            }
            .onFailure { failed("$it", "поиск не запустился, пробую снова…") }
    }

    private fun failed(why: String, say: String) {
        fails++
        val wait = retryDelay(fails)
        // the first tries and then about once an hour: a unit whose Bluetooth never comes up mustn't fill the log
        if (fails <= RETRY_MS.size || fails % 12 == 0) SsmTrace.log("TPMS $why, try $fails, again in ${wait / 1000} s")
        status.value = say
        val r = Runnable { retry = null; begin() }
        retry = r
        main.postDelayed(r, wait)
    }

    fun stop(ctx: Context) {
        app = ctx.applicationContext
        main.post { end() }
    }

    @SuppressLint("MissingPermission")
    private fun end() {
        retry?.let { main.removeCallbacks(it) }; retry = null
        fails = 0
        status.value = ""
        val c = cb ?: return
        cb = null
        // nothing is heard from now on: the last pressures would stay for good
        Repo.tyres.value = emptyMap()
        runCatching { (app?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bluetoothLeScanner?.stopScan(c) }
    }

    private const val SCAN_FAILED_ALREADY_STARTED = 1
    private const val NO_BT = "в магнитоле нет Bluetooth для датчиков"

    @SuppressLint("MissingPermission")
    private fun handle(r: ScanResult) {
        val rec = r.scanRecord ?: return
        val name = runCatching { rec.deviceName ?: r.device.name }.getOrNull() ?: ""
        noteHeard(r.device.address, name)
        val md = rec.manufacturerSpecificData
        for (i in 0 until md.size()) {
            val company = md.keyAt(i)
            val d = md.valueAt(i) ?: continue
            if (company == 0x0100 && d.size >= 16 && (d[0].toInt() and 0xF0) == 0x80) {
                parse(d)
                return
            }
        }
        if (name.contains("TPMS", true) && unknown.add(r.device.address)) {
            val raw = (0 until md.size()).joinToString(" ") { "%04X:%s".format(md.keyAt(it), md.valueAt(it).toHex()) }
            SsmTrace.log("TPMS unknown $name ${r.device.address}: $raw")
        }
    }

    /** The first minute of a scan: how many devices it heard at all, so a log tells a deaf scan from no sensors. */
    private fun noteHeard(address: String, name: String) {
        if (heardSaid) return
        main.post { noteHeardNow(address, name) }
    }

    private fun noteHeardNow(address: String, name: String) {
        if (heardSaid) return
        heard += address
        if (name.contains("TPMS", true)) heardTpms += address
    }

    private fun parse(d: ByteArray) {
        val f = TyreFrame.of(d) ?: return
        val now = kg.forester.sg.data.Mono.ms()
        val moving = moving()
        val place = wheels.place(f.id, f.index, now, moving) ?: return
        save()
        val wheel = place.wheel
        val bar = f.bar
        // slow leak: more than 0.15 bar lost against the oldest reading of the last 10 minutes, once those span 5 minutes
        val h = history.getOrPut(f.id) { ArrayDeque() }
        h.addLast(now to bar)
        while (h.isNotEmpty() && now - h.first().first > 10 * 60_000L) h.removeFirst()
        val leak = h.size > 5 && h.first().second - bar > 0.15f && now - h.first().first > 5 * 60_000L
        if (bar >= HAD_BAR) hadMs[f.id] = now
        val had = hadMs[f.id]?.let { now - it < 60 * 60_000L } ?: false
        Repo.tyres.value = Repo.tyres.value.filterValues { it.sensor != f.id } + (wheel to TyreReading(f.id, bar, f.tempC, f.battery, now, leak, idle = bar < 0.3f && !had))
        val w = NAMES[wheel]?.lowercase() ?: wheel
        if (TyreWheels.low(f, Repo.settings.tpmsMinBar, had, place.sure, moving))
            Alerts.raise("tyre$wheel", "Низкое давление: $w колесо %.1f бар".format(bar), Alerts.Level.DANGER, 10 * 60_000L)
        else if (leak && (place.sure || moving != false))
            Alerts.raise("leak$wheel", "$w колесо теряет давление: %.1f бар".format(bar), Alerts.Level.WARN, 15 * 60_000L)
    }

    /** Which sensor is on which wheel (see [TyreWheels]); what it learns is kept in the settings. */
    private val wheels by lazy { TyreWheels(json(Repo.settings.tpmsWheels).filterValues { it in WHEELS }, json(Repo.settings.tpmsOwn)) }

    /** When each sensor last had a pressure worth the name: 0 bar after it is a tyre gone flat. */
    private val hadMs = HashMap<String, Long>()
    private const val HAD_BAR = 0.8f

    private fun json(text: String): Map<String, String> = runCatching {
        val o = JSONObject(text)
        o.keys().asSequence().associateWith { o.optString(it) }
    }.getOrDefault(emptyMap())

    private fun save() {
        val hand = JSONObject(wheels.handPlaced as Map<*, *>).toString()
        val own = JSONObject(wheels.learned as Map<*, *>).toString()
        if (hand != savedHand) { savedHand = hand; Repo.settings.tpmsWheels = hand }
        if (own != savedOwn) {
            savedOwn = own
            Repo.settings.tpmsOwn = own
            SsmTrace.log("TPMS: ${wheels.learned.size} wheels have a sensor of their own by the road")
        }
    }

    private var savedHand = ""
    private var savedOwn = ""

    /** The car moves: by the ECU's speed, else the satellites'; null when neither is there. */
    private fun moving(): Boolean? {
        if (Repo.demoOn.value) return null
        val gps = Repo.gps.value?.takeIf { it.speedKnown && it.arrivedMs > 0L && kg.forester.sg.data.Mono.ms() - it.arrivedMs in 0..10_000L }?.speedKmh
        return (Repo.live.value.speedKmh?.toFloat() ?: gps ?: return null) > 15f
    }

    /** Takes off what has not been heard for [TyreReading.STALE_MS]; a low or leaking one stays, with its age beside it. */
    private fun sweep() {
        val now = kg.forester.sg.data.Mono.ms()
        val min = Repo.settings.tpmsMinBar
        val all = Repo.tyres.value
        val fresh = all.filterValues { it.stands(now, min) }
        if (fresh.size != all.size) Repo.tyres.value = fresh
        if (cb != null || fresh.isNotEmpty()) main.postDelayed(sweeper, 60_000L)
    }

    private val sweeper = Runnable { sweep() }

    /** Puts the sensor now shown at [from] on wheel [to] (and the one at [to] where [from] was). */
    fun swap(from: String, to: String) {
        val t = Repo.tyres.value
        val a = t[from]; val b = t[to]
        a?.let { wheels.putByHand(it.sensor, to) }
        b?.let { wheels.putByHand(it.sensor, from) }
        save()
        Repo.tyres.value = t - from - to + listOfNotNull(a?.let { to to it }, b?.let { from to it })
    }
}
