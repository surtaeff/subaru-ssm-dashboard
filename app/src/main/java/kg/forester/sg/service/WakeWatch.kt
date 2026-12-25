package kg.forester.sg.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import kg.forester.sg.MainActivity
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val ACC_ACTIONS = listOf("com.fyt.boot.ACCON", "com.glsx.boot.ACCON", "android.intent.action.ACC_ON")
private const val SLEEP_GAP = "deep sleep"
private const val SAME_WAKE_MS = 60_000L

/**
 * Which wakes are the unit coming back from sleep: ACC or a gap in the deep-sleep time, once per wake. Not the screen or
 * an unlock, which happen any time. Counted apart from [WakeWatch]'s own 60 s, where the screen, coming first, would use ACC up.
 */
class SleepWakes {
    private var lastMs = Long.MIN_VALUE

    fun take(why: String, nowMs: Long): Boolean {
        if (why !in ACC_ACTIONS && !why.startsWith(SLEEP_GAP)) return false
        if (lastMs != Long.MIN_VALUE && nowMs - lastMs < SAME_WAKE_MS) return false
        lastMs = nowMs
        return true
    }
}

/**
 * «Открывать приложение при пуске двигателя»: whether to bring the app up when the engine has run [holdMs] above
 * [rpmOn]. Armed when the service starts and at every ACC on or sleep gap, then decided once: a remote starter cuts
 * ACC while cranking, so the unit sleeps and wakes again within the minute (the wake's 60 s guard swallowed that
 * second wake, and the driver had to tap the icon each time). Not when the app is already in front, not when the
 * driver has left it for another app since ([userLeft]: navigation stays), not when the engine first ran more than
 * [windowMs] after the wake (a drive going on). A stall and restart in the same ignition starts nothing. Never while
 * the car moves, and never for an engine already running when a service restart (no wake) armed it.
 */
class EngineStartFront(
    private val holdMs: Long = 2000L, private val windowMs: Long = 5 * 60_000L, private val rpmOn: Int = 400,
    private val movingKmh: Float = 5f,
) {
    private var armedAt = NOT_ARMED
    private var left = false
    private var runSince = 0L
    /** The engine was seen stopped since the arm, or the arm is a wake (where a running engine is the remote starter's). */
    private var seenOff = true

    /**
     * [wake]: an ACC on, a sleep gap or a fresh boot. False: the service (re)started some other time — Android brings a
     * killed sticky service back, an update restarts it — maybe in the middle of a drive, so only an engine seen
     * stopped first and then started counts, or the dashboard would cover the driver's navigation.
     */
    fun arm(now: Long, wake: Boolean = true) { armedAt = now; left = false; runSince = 0L; seenOff = wake }

    /** The driver chose another app (Home, recents, a shortcut): the app stays where it is until the next wake. */
    fun userLeft() { left = true }

    /** One sample of the engine speed (and the car's, km/h, null unknown); true: bring the app to the front now. */
    fun sample(rpm: Int?, now: Long, onScreen: Boolean, speedKmh: Float? = null): Boolean {
        if (armedAt == NOT_ARMED) return false
        if (rpm == null || rpm <= rpmOn) { if (rpm != null) seenOff = true; runSince = 0L; return false }
        // running already when a service restart armed it: no start to answer
        if (!seenOff) { armedAt = NOT_ARMED; return false }
        if (runSince == 0L) runSince = now
        if (now - runSince < holdMs) return false
        // the car rolling: a drive, never covered by the dashboard
        val open = !onScreen && !left && runSince - armedAt <= windowMs && (speedKmh ?: 0f) <= movingKmh
        armedAt = NOT_ARMED
        return open
    }

    private companion object { const val NOT_ARMED = Long.MIN_VALUE }
}

/**
 * Notices the head unit waking up from ACC sleep while the service is still alive. Head units don't cold-boot,
 * so BOOT_COMPLETED rarely comes, and since Android 8 the FYT "ACC on" broadcasts don't reach receivers declared
 * in the manifest; registered here at run time they do. As a fallback, a jump in deep-sleep time between two
 * ticks means the unit slept, whatever the firmware sends.
 */
class WakeWatch(private val ctx: Context, private val onSleptWake: () -> Unit, private val onWake: (String) -> Unit) {
    private var lastWakeMs = 0L
    private val sleepWakes = SleepWakes()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val a = i.action ?: "?"
            // before wake()'s once-a-minute limit: the ECU link waits for these (see UnitPower)
            if (a in ACC_ACTIONS) { UnitPower.state.accOn(); HeadUnitSign.accSeen() }
            if (a == Intent.ACTION_SCREEN_ON) UnitPower.state.screenOn()
            wake(a)
        }
    }

    /**
     * USB lines: a cable that drops and comes back every few seconds must not fill the log, but a cap for the whole
     * process (it lives for days on a head unit) hid the events that matter later. DMHB8RKL (NWD, 2026-11-26): the
     * KKL cable failed with «USB get_status request failed» 2 s into each phone call while the unit's Fibocom modem
     * came up on a new USB path, and the attach / detach lines had run out days before.
     */
    private val usbLines = UsbLineBudget()

    /**
     * The going-down side, logged (see [RunTrail]): the screen off, ACC off as the firmware may send it, a shutdown, a
     * USB device leaving or coming. A death right after them is the unit's sleep, not a fault of ours. ACC off and the
     * screen also go to [UnitPower]: the ECU's silence after them is the ignition, not a mute to reset the line for.
     */
    private val offReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val a = i.action ?: return
            if (a in ACC_OFF_ACTIONS) { UnitPower.state.accOff(); HeadUnitSign.accSeen() }
            if (a == Intent.ACTION_SCREEN_OFF) UnitPower.state.screenOff()
            val usb = a == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED || a == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED
            // a USB modem plugged in or out: the mobile network's icon and its setting look again
            if (usb) kg.forester.sg.data.MobileSignal.usbChanged(c)
            // the search for the cable looks at once, not at the end of its two seconds
            if (a == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) UsbArrival.came()
            if (usb && !usbLines.take(SystemClock.elapsedRealtime())) return
            @Suppress("DEPRECATION")
            val dev = if (usb) i.getParcelableExtra<android.hardware.usb.UsbDevice>(android.hardware.usb.UsbManager.EXTRA_DEVICE) else null
            val line = "unit: ${a.substringAfterLast('.')}" + (dev?.let { " %04X:%04X".format(it.vendorId, it.productId) } ?: "")
            kg.forester.sg.RunTrail.note(line)
            SsmTrace.log(line, keep = true)
        }
    }

    private var scope: CoroutineScope? = null

    fun start(scope: CoroutineScope) {
        this.scope = scope
        // a service started by the boot or by an ACC on of the manifest's receiver counts as a wake for «при пуске
        // двигателя»; started otherwise (Android bringing a killed one back mid-drive, an update) it waits for the
        // engine to stop and start
        SystemClock.elapsedRealtime().let { armEngineStart(it, wake = it < BOOT_WAKE_MS || it - broadcastWakeAt < SAME_WAKE_MS) }
        MusicOnStart.start(ctx, scope, "start")
        val f = IntentFilter().apply {
            ACTIONS.forEach { addAction(it) }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(receiver, f)
        }
        val off = IntentFilter().apply { OFF_ACTIONS.forEach { addAction(it) } }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(offReceiver, off, Context.RECEIVER_EXPORTED)
            else ctx.registerReceiver(offReceiver, off)
        }
        scope.launch {
            // elapsedRealtime counts deep sleep, uptimeMillis doesn't: their gap grows only while the unit sleeps
            var slept = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()
            while (isActive) {
                delay(5000)
                val now = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()
                if (now - slept > 20_000) wake("$SLEEP_GAP %d s".format((now - slept) / 1000))
                slept = now
            }
        }
    }

    fun stop() {
        runCatching { ctx.unregisterReceiver(receiver) }
        runCatching { ctx.unregisterReceiver(offReceiver) }
    }

    private fun wake(why: String) {
        val now = SystemClock.elapsedRealtime()
        // every ACC on, even the second one within the minute that the guards below let through only once
        if (why in ACC_ACTIONS || why.startsWith(SLEEP_GAP)) armEngineStart(now)
        if (sleepWakes.take(why, now)) onSleptWake()
        if (now - lastWakeMs < 60_000) return // the screen, ACC and the sleep gap all come at once
        lastWakeMs = now
        SsmTrace.log("wake: $why", keep = true)
        kg.forester.sg.RunTrail.note("wake: $why")
        onWake(why)
        scope?.let { MusicOnStart.start(ctx, it, "wake") }
    }

    companion object {
        val ACTIONS = listOf(
            Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT,
        ) + ACC_ACTIONS

        /** ACC off under the names FYT-like firmware may use (as for ACC on). */
        val ACC_OFF_ACTIONS = listOf("com.fyt.boot.ACCOFF", "com.glsx.boot.ACCOFF", "android.intent.action.ACC_OFF")

        /** Logged: ACC off, a shutdown, USB coming and going; ACC off and the screen off also go to [UnitPower]. */
        val OFF_ACTIONS = listOf(Intent.ACTION_SCREEN_OFF, Intent.ACTION_SHUTDOWN) + ACC_OFF_ACTIONS + listOf(
            android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED, android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED,
        )

        /** Set by [MainActivity] between onResume and onPause. */
        @Volatile var appOnScreen = false

        /** Its window has the focus: no window of the system's over it. */
        @Volatile var appFocused = false

        private val engineStart = EngineStartFront()

        /** A service started this soon after the unit booted: the boot was the wake. */
        private const val BOOT_WAKE_MS = 3 * 60_000L

        /** When [BootReceiver] last had a boot or an ACC on (elapsedRealtime): the process may have died in the sleep. */
        @Volatile private var broadcastWakeAt = Long.MIN_VALUE / 2

        /** [BootReceiver]: a boot or ACC on came, the service it starts is a wake's (not an update's or Android's restart). */
        fun broadcastWake() { broadcastWakeAt = SystemClock.elapsedRealtime() }

        private fun armEngineStart(now: Long, wake: Boolean = true) = synchronized(engineStart) { engineStart.arm(now, wake) }

        /** [MainActivity.onUserLeaveHint]: the driver went to another app; a screen going dark or a sleep is no such choice. */
        fun userLeft() = synchronized(engineStart) { engineStart.userLeft() }

        /** Each engine sample of a real link: the app comes up once the engine runs, if the driver asked for it. */
        fun engineSample(ctx: Context, rpm: Int?, speedKmh: Int?) {
            if (!Repo.settings.openOnEngineStart) return
            // the ECU's speed, else a fresh GPS one
            val now = SystemClock.elapsedRealtime()
            val speed = speedKmh?.toFloat()
                ?: Repo.gps.value?.takeIf { it.speedKnown && !it.network && it.arrivedMs > 0 && now - it.arrivedMs < 5000 }?.speedKmh
            val open = synchronized(engineStart) { engineStart.sample(rpm, now, appOnScreen, speed) }
            if (open) bringToFront(ctx, "engine start")
        }

        /** Brings the dashboard up after a wake if the driver asked for it (needs «поверх других приложений»). */
        /**
         * «Открывать приложение»: the app on screen for the wake [why] (an action, «deep sleep N s»), by [WakePolicy]:
         * on a head unit always, on a phone or tablet only for the car's wake (the screen on, charging, an adapter).
         */
        fun openApp(ctx: Context, why: String = "wake") {
            if (!Repo.settings.autostartApp) return
            val headUnit = HeadUnitSign.headUnit(ctx)
            val interactive = DeviceNow.interactive(ctx)
            val charging = DeviceNow.charging(ctx)
            val near = DeviceNow.adapterNear(ctx)
            // only looked at when it decides: a phone or tablet on battery with its screen on and an adapter
            val cable = !headUnit && interactive && near && !charging && DeviceNow.serialOnUsb(ctx)
            if (!WakePolicy.shouldOpen(WakePolicy.why(why), headUnit, interactive, charging, near, cable)) {
                SsmTrace.log("wake ($why): not opening the app on a phone/tablet: ${WakePolicy.whyNot(interactive, charging, near)}")
                return
            }
            bringToFront(ctx, "wake")
        }

        private fun bringToFront(ctx: Context, why: String) {
            if (Build.VERSION.SDK_INT >= 29 && !android.provider.Settings.canDrawOverlays(ctx)) {
                SsmTrace.log("$why: no overlay permission, the app can't open itself")
                return
            }
            // already in front: starting it again only races the Teyes launcher waking at the same moment, after
            // which bits of the launcher's widgets could stay drawn over the dashboard until a restart
            if (appOnScreen) { SsmTrace.log("$why: the app is already on screen"); return }
            SsmTrace.log("$why: opening the app")
            runCatching {
                ctx.startActivity(
                    Intent(ctx, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }.onFailure { SsmTrace.log("$why: open failed $it") }
        }
    }
}

/** At most [max] USB lines in any [windowMs]: a flapping cable is cut short, the next hour's events still show. */
class UsbLineBudget(private val max: Int = 12, private val windowMs: Long = 10 * 60_000L) {
    private val times = ArrayDeque<Long>()

    @Synchronized fun take(now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() >= windowMs) times.removeFirst()
        if (times.size >= max) return false
        times.addLast(now)
        return true
    }
}
