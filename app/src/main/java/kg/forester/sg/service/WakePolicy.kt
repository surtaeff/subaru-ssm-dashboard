package kg.forester.sg.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter

/**
 * Whether a wake brings the app on screen («Открывать приложение при запуске»).
 *
 * On a head unit a wake is the ignition: the screen comes on with it, and the app is wanted there. A phone or a
 * tablet wakes for anything: F87H4RUJ (a tablet, 40 h out of the car) woke from deep sleep 334 times, every 2-10 min,
 * and the app came to the front each time, over whatever was open, with the screen on to keep. There a wake counts
 * only as the car's one: the screen on, the device charging (the car's charger comes on with the ignition) and an
 * adapter there (a USB device, or the link up, or a Bluetooth/Wi-Fi one picked in the settings).
 */
object WakePolicy {
    enum class Why { ACC, SLEEP_GAP, SCREEN, BOOT, OTHER }

    fun why(action: String): Why = when {
        action.contains("ACCON") || action.contains("ACC_ON") -> Why.ACC
        action.startsWith("deep sleep") -> Why.SLEEP_GAP
        action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT -> Why.SCREEN
        action == Intent.ACTION_BOOT_COMPLETED || action.contains("QUICKBOOT") || action.contains("BOOT_COMPLETED") -> Why.BOOT
        else -> Why.OTHER
    }

    /**
     * Open the app for [why]? [headUnit]: see [HeadUnitSign]; [interactive]: the screen is on; [charging]: on external
     * power; [adapterNear]: a USB device attached, the link up or a wireless adapter picked; [cableOnUsb]: a USB serial
     * chip attached (the KKL cable: a phone or tablet out of the car has none). The cable counts as the car's power: a
     * generic head unit (no known service, no ACC broadcast) whose fake battery says «unplugged» opened on every wake up
     * to 1.0-beta19, and would never open by the charger alone.
     */
    fun shouldOpen(why: Why, headUnit: Boolean, interactive: Boolean, charging: Boolean, adapterNear: Boolean,
                   cableOnUsb: Boolean = false): Boolean = when {
        // as up to 1.0-beta19: the wake is the ignition
        headUnit -> true
        // an ACC broadcast makes the unit a head unit ([HeadUnitSign.accSeen]); a stray one on a phone is nothing
        why == Why.ACC -> interactive && charging
        why == Why.OTHER -> false
        // a phone or tablet: only the car's wake, never with the screen off
        else -> interactive && adapterNear && (charging || cableOnUsb)
    }

    /** For the log: why a wake did not open the app. */
    fun whyNot(interactive: Boolean, charging: Boolean, adapterNear: Boolean): String = listOfNotNull(
        "the screen is off".takeIf { !interactive },
        "not charging".takeIf { !charging },
        "no adapter".takeIf { !adapterNear },
    ).joinToString(", ").ifEmpty { "not the car's wake" }
}

/**
 * Whether this device is a car head unit: it has sent an ACC broadcast (kept from then on), or a known head-unit
 * family's service is installed. A generic unit with neither still opens on the car's wake by [WakePolicy]'s phone
 * rule (its screen on, its «battery» charging, the cable on USB).
 */
object HeadUnitSign {
    @Volatile private var signs: Boolean? = null

    fun headUnit(ctx: Context): Boolean {
        if (kg.forester.sg.data.Repo.settings.accSeen) return true
        return signs ?: runCatching { of(kg.forester.sg.service.audio.PlatformProbe.quick(ctx.applicationContext, launchers = false)) }
            .getOrDefault(false).also { signs = it }
    }

    /**
     * Any head-unit family's own package or class, not only a family the audio code would drive: a Topway unit is told
     * apart there by TWUtil's open answering (B73CBUF9 and Q5255HMQ: «platform topway classes=android.tw.john.TWUtil
     * tw_open=0», never an ACC broadcast), which the quick look doesn't try, and TS by its binder. No phone or tablet
     * has any of them.
     */
    internal fun of(s: kg.forester.sg.service.audio.PlatformSignals): Boolean =
        s.packages.isNotEmpty() || s.classes.isNotEmpty() ||
            kg.forester.sg.service.audio.detectFamily(s).id != kg.forester.sg.service.audio.GENERIC

    /** An ACC on/off broadcast came: a head unit, from now on. */
    fun accSeen() {
        val s = kg.forester.sg.data.Repo.settings
        if (!s.accSeen) s.accSeen = true
    }
}

/** What the device is doing now, for [WakePolicy] and [IdlePolicy]. */
object DeviceNow {
    fun interactive(ctx: Context): Boolean =
        runCatching { ctx.getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrDefault(true)

    fun charging(ctx: Context): Boolean = runCatching {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@runCatching true
        b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0 || !b.getBooleanExtra(android.os.BatteryManager.EXTRA_PRESENT, true)
    }.getOrDefault(true)

    fun usbAttached(ctx: Context): Boolean =
        runCatching { (ctx.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager).deviceList.isNotEmpty() }.getOrDefault(false)

    /**
     * A USB serial chip attached (CH340, FTDI, CP210x, PL2303, CDC): the KKL cable, so the device is in the car. Not any
     * USB device: a tablet's keyboard or card reader at home is none (F87H4RUJ had its CH340 and a card reader on the
     * car's hub, and nothing out of the car).
     */
    fun serialOnUsb(ctx: Context): Boolean = runCatching {
        com.hoho.android.usbserial.driver.UsbSerialProber.getDefaultProber()
            .findAllDrivers(ctx.getSystemService(Context.USB_SERVICE) as android.hardware.usb.UsbManager).isNotEmpty()
    }.getOrDefault(false)

    fun adapterNear(ctx: Context): Boolean {
        val s = kg.forester.sg.data.Repo.settings
        return usbAttached(ctx) || kg.forester.sg.data.Repo.link.value == kg.forester.sg.data.LinkState.CONNECTED ||
            s.adapter in WIRELESS
    }

    private val WIRELESS = setOf("elm_bt", "mt_bt", "elm_wifi")
}

/**
 * «Ожидаю адаптер» on a phone or tablet out of the car: F87H4RUJ (a tablet, 40 h with no car) asked the location
 * service 1129 times and looked for a Wi-Fi ELM327 892 times, GPS and Wi-Fi lines 70 % of its journal. With no adapter
 * for [AFTER_MS], the screen off and no charger, a device that is no head unit stops GPS and the adapter search; the
 * screen on, a charger or a USB device brings them back at once.
 */
class IdlePolicy(private val afterMs: Long = AFTER_MS) {
    /** elapsedRealtime since when there has been no adapter, -1 while there is one. */
    private var noAdapterSince = -1L
    @Volatile var on = false
        private set

    /** An adapter (a cable on USB, a wireless session, the ECU) is there: never idle. */
    fun adapter() { noAdapterSince = -1L; on = false }

    /**
     * A round of the search with no adapter at [now] (elapsedRealtime). Returns the change: true on going idle, false
     * on leaving it, null for none.
     */
    fun round(now: Long, headUnit: Boolean, interactive: Boolean, charging: Boolean, usbAttached: Boolean): Boolean? {
        if (noAdapterSince < 0 || now < noAdapterSince) noAdapterSince = now
        val idle = !headUnit && !interactive && !charging && !usbAttached && now - noAdapterSince >= afterMs
        if (idle == on) return null
        on = idle
        // back from it: the next idle needs another [afterMs] of nothing (the driver may be about to plug in)
        if (!idle) noAdapterSince = now
        return idle
    }

    companion object {
        const val AFTER_MS = 10 * 60_000L
    }
}
