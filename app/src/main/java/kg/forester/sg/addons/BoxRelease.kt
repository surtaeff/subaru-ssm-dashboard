package kg.forester.sg.addons

import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the SensorBox link says last when its session ends because «SensorBox» was switched off in «Дополнениях».
 *
 * Silence alone is not enough: after 3 s the box puts each output in its own «lost» state, and the fan templates have
 * «включить» there (a frozen head unit must not cook the engine), «оставить как было» keeps an output on. Switched off
 * on purpose, nothing of the box may stay on: `X` switches every output off now, `H 0` disarms the heartbeat so the
 * box does not go to its failsafe after it. Switched on again, the relay engine sets the outputs up anew and arms the
 * heartbeat with `H 3000` (a new session). Any other end (the cable out, the service stopped, the app frozen) keeps
 * the failsafe: that is what it is for.
 *
 * The app killed between the switch and those two lines (a crash, the unit's memory killer) left the box in its lost
 * states with nobody to talk to it. So the switch-off is written down first ([KEY], with commit), the lines clear it,
 * and the next start with the add-on still off looks for the box once ([afterCrash]): a device with a remembered box's
 * ids that answers «I SENSORBOX» is told both lines. Nothing else is written to any device.
 */
object BoxRelease {
    /** [known]: the session talked to the box; [addonOn]: «SensorBox» is on now. */
    fun lines(known: Boolean, addonOn: Boolean): List<String> = if (known && !addonOn) listOf("X", "H 0") else emptyList()

    const val KEY = "boxReleasePending"
    /** How long the start looks for the box: the ECU loop may hold the same chip a while first. */
    const val WINDOW_MS = 90_000L

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var wasOn: Boolean? = null
    @Volatile private var log: (String) -> Unit = {}

    /** Pure: what a change of the add-on does to the note. True: write it, false: clear it, null: leave it. */
    fun noteOnChange(wasOn: Boolean?, on: Boolean): Boolean? = when {
        on -> false // the next session sets the box up anew
        wasOn == true -> true
        else -> null
    }

    /** Starts that look for the box before the note is let go: a box taken out for good must not cost every start 90 s. */
    const val MAX_STARTS = 5
    const val STARTS_KEY = "boxReleaseStarts"

    /** Pure: this start looks for the box to release it; [starts]: the starts that looked already without finding it. */
    fun seekAtStart(pending: Boolean, addonOn: Boolean, starts: Int = 0): Boolean = pending && !addonOn && starts < MAX_STARTS

    /**
     * Pure: what to write to a device that said [line]: the two lines only to the box's own answer, and only while the
     * note is still there and the add-on still off (switched on meanwhile, its loop sets the box up anew).
     */
    fun answer(line: String, pending: Boolean, addonOn: Boolean): List<String> =
        if (kg.forester.sg.data.SensorBox.parseInfo(line.trim(), "") != null && seekAtStart(pending, addonOn)) lines(known = true, addonOn = false)
        else emptyList()

    /**
     * Pure: the devices worth asking: a remembered box's ids, permission given, and not [excluded] (an ECU adapter, a
     * cable an ECU answered on in this run, a colour screen: by VID:PID alone a CH340 KKL looks like a CH340 box).
     */
    fun worthAsking(ids: List<String>, remembered: List<String>, permitted: List<Boolean>, excluded: List<Boolean> = ids.map { false }): List<Int> =
        ids.indices.filter { permitted[it] && !excluded[it] && kg.forester.sg.service.BoxFirst.remembered(remembered, ids[it]) }

    /** Says [lines] through [write]; true only when every one went out (then the note may go). */
    fun say(lines: List<String>, write: (String) -> Unit): Boolean =
        lines.isNotEmpty() && lines.map { l -> runCatching { write(l) }.isSuccess }.all { it }

    /** From [Addons.init]: [on] is «SensorBox» as the state was loaded. */
    fun init(ctx: Context, on: Boolean, log: (String) -> Unit) {
        prefs = ctx.applicationContext.getSharedPreferences(AddonStore.FILE, Context.MODE_PRIVATE)
        this.log = log
        wasOn = on
    }

    /** From the add-ons' listener, before the box loop is stopped: the crash this is for may come next. */
    fun changed(on: Boolean) {
        val p = prefs
        val note = noteOnChange(wasOn, on)
        wasOn = on
        if (p == null || note == null) return
        if (note) runCatching { p.edit().putInt(STARTS_KEY, 0).putBoolean(KEY, true).commit() }
        else if (p.getBoolean(KEY, false)) p.edit().putBoolean(KEY, false).apply()
    }

    fun pending(): Boolean = prefs?.getBoolean(KEY, false) == true

    /** The box heard both lines. */
    fun sent() {
        prefs?.takeIf { it.getBoolean(KEY, false) }?.edit()?.putBoolean(KEY, false)?.apply()
    }

    /** At the service's start: with «SensorBox» off and a switch-off the box never heard, find the box and tell it. */
    fun afterCrash(scope: CoroutineScope, usb: UsbManager) {
        val starts = prefs?.getInt(STARTS_KEY, 0) ?: 0
        if (pending() && !Addons.isOn(AddonCatalog.SENSORBOX) && starts >= MAX_STARTS) {
            log("SensorBox: not found in $starts starts after an interrupted switch-off; no longer looked for")
            prefs?.edit()?.putBoolean(KEY, false)?.apply()
            return
        }
        if (!seekAtStart(pending(), Addons.isOn(AddonCatalog.SENSORBOX), starts)) return
        prefs?.edit()?.putInt(STARTS_KEY, starts + 1)?.apply()
        log("SensorBox: switched off without the box being told; looking for it")
        scope.launch(Dispatchers.IO) {
            val until = System.currentTimeMillis() + WINDOW_MS
            while (System.currentTimeMillis() < until && pending() && !Addons.isOn(AddonCatalog.SENSORBOX)) {
                if (runCatching { tryOnce(usb) }.getOrDefault(false)) {
                    sent()
                    log("SensorBox: released (X, H 0) after an interrupted switch-off")
                    return@launch
                }
                delay(5000)
            }
            if (pending()) log("SensorBox: not found to release; again at the next start")
        }
    }

    private suspend fun tryOnce(usb: UsbManager): Boolean {
        val remembered = runCatching { kg.forester.sg.data.Repo.settings.boxUsbIds }.getOrDefault("").split(',').filter { it.isNotEmpty() }
        if (remembered.isEmpty()) return false
        val drivers = runCatching { kg.forester.sg.service.SensorBoxLink.drivers(usb) }.getOrDefault(emptyList())
        val ids = drivers.map { kg.forester.sg.service.BoxFirst.id(it.device.vendorId, it.device.productId, kg.forester.sg.service.UsbDeviceRegistry.serial(it.device)) }
        val ecu = kg.forester.sg.service.SensorBoxLink.ecuAnsweredOn()
        val screens = kg.forester.sg.service.ScreenLink.knownScreens
        val excluded = drivers.map { d ->
            d.device.deviceName in ecu || d.device.deviceName in screens || kg.forester.sg.service.UsbDeviceRegistry.isEcuAdapter(d.device)
        }
        val ask = worthAsking(ids, remembered, drivers.map { usb.hasPermission(it.device) }, excluded)
        for (i in ask) if (release(usb, drivers[i])) return true
        return false
    }

    /** Open, ask «?», and only to an «I SENSORBOX» answer say the two lines. */
    private suspend fun release(usb: UsbManager, d: UsbSerialDriver): Boolean {
        val reg = kg.forester.sg.service.UsbDeviceRegistry
        if (!reg.available(d.device, reg.BOX)) return false
        val lease = reg.claim(d.device, reg.BOX) ?: return false
        try {
            val conn = usb.openDevice(d.device) ?: return false
            val port = d.ports[0]
            try {
                port.open(conn)
                port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                if (!kg.forester.sg.service.ScreenLink.isScreen(d.device.vendorId)) {
                    runCatching { port.dtr = true } // as the link does: a 32U4 waits for DTR, a Nano restarts on it
                    delay(2200)
                } else delay(300)
                val buf = ByteArray(4096)
                val line = StringBuilder()
                val end = System.currentTimeMillis() + 4000
                var askedAt = 0L
                while (System.currentTimeMillis() < end && lease.permitted) {
                    if (System.currentTimeMillis() - askedAt > 1500) { port.write("?\r\n".toByteArray(), 300); askedAt = System.currentTimeMillis() }
                    val n = runCatching { port.read(buf, 200) }.getOrDefault(-1)
                    if (n < 0) return false
                    for (k in 0 until n) {
                        val c = (buf[k].toInt() and 0xFF).toChar()
                        if (c == '\n' || c == '\r') {
                            if (kg.forester.sg.data.SensorBox.parseInfo(line.toString().trim(), "") != null) {
                                // the add-on and the note looked at again now, seconds after the search began
                                val out = answer(line.toString(), pending(), Addons.isOn(AddonCatalog.SENSORBOX))
                                return say(out) { port.write("$it\n".toByteArray(Charsets.ISO_8859_1), 300) }
                            }
                            line.clear()
                        } else if (line.length < 400) line.append(c)
                    }
                }
                return false
            } finally {
                runCatching { port.close() }
                runCatching { conn.close() }
            }
        } finally {
            lease.close()
        }
    }
}
