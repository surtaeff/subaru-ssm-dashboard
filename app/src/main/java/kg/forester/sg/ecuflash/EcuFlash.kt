package kg.forester.sg.ecuflash

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.hoho.android.usbserial.driver.UsbSerialDriver
import kg.forester.sg.data.Repo
import kg.forester.sg.flash.EspFlasher
import kg.forester.sg.flash.FirmwareFlasher
import kg.forester.sg.flash.FlashState
import kg.forester.sg.rom.RomStore
import kg.forester.sg.service.EcuLink
import kg.forester.sg.service.HeadUnitSign
import kg.forester.sg.service.ScreenLink
import kg.forester.sg.service.SensorBoxLink
import kg.forester.sg.service.UsbDeviceRegistry
import kg.forester.sg.service.UsbOwnership
import kg.forester.sg.ssm.KklTransport
import kg.forester.sg.ssm.OpenPort13
import kg.forester.sg.ssm.OpenPort2
import kg.forester.sg.ssm.PortReader
import kg.forester.sg.ssm.Slcan
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the screen shows of the work with the ECU's ROM. */
sealed class EcuFlashState {
    object Idle : EcuFlashState()
    /** [stoppable]: nothing has been erased, and «Остановить» does no harm. */
    class Working(val phase: FlashPhase, val done: Float, val stoppable: Boolean) : EcuFlashState()
    /** The ROM is on the disk as [file]. */
    class Copied(val ecu: String, val file: File) : EcuFlashState()
    /** The trial is passed: what the real write will do, for the driver to agree to. */
    class Tried(val plan: FlashPlan, val changes: List<FlashChange>, val elsewhere: Int) : EcuFlashState()
    class Written(val name: String, val back: Boolean) : EcuFlashState()
    /**
     * [begun]: an erase was made and the ECU does not hold a whole ROM now. [asleep]: it did not answer or let nothing in, and only
     * the ignition helps. [entered]: our program is or may be in the ECU, and the ignition has to be switched off.
     */
    class Failed(val text: String, val begun: Boolean, val asleep: Boolean = false, val entered: Boolean = false) : EcuFlashState()
}

/**
 * The work with the ECU's ROM: takes the cable from the ECU loop, keeps the phone awake, and runs one [FlashSession] on a thread
 * of its own. The cable stays here until [finish]: the loop must not talk to an ECU that runs our program.
 */
object EcuFlash {
    val state = MutableStateFlow<EcuFlashState>(EcuFlashState.Idle)
    /** A write was begun and is not finished: known from the note on the disk, after a restart of the app too. */
    val pending = MutableStateFlow(false)
    /**
     * The ECU loop, the USB repairs and the update keep out: the cable is in use here, or the ECU waits for the rest of a write.
     * Then no other question may go to it either: over CAN its program could take one for the end of a command cut off.
     */
    val busy: Boolean get() = open || pending.value || state.value.let { it is EcuFlashState.Working || it is EcuFlashState.Tried || it is EcuFlashState.Failed && it.begun }
    /**
     * The section is on the screen, before the work and after it. The poll stands then too: the cable is quiet while the driver
     * reads and ticks (on a bench its traffic made the phone's panel press by itself), and after the work the ECU runs our
     * program and would not answer anyway.
     */
    @Volatile private var open = false
    /** The device the ECU loop had when it was sent away: the one to take if there are several. */
    @Volatile private var loopHad: String? = null

    fun onScreen(yes: Boolean) {
        if (yes && !open) loopHad = SensorBoxLink.ecuDevice
        open = yes
    }

    /** Something is or may be erased: the app must not be closed. */
    val writing: Boolean get() = state.value.let { it is EcuFlashState.Working && !it.stoppable }

    /** Reads the note: at the app's start, off the main thread or not, it is a few bytes. */
    fun look(ctx: Context) { pending.value = shelf(ctx).note() != null }

    /** The driver says the ECU was put right by other means: the note goes, the copies stay. */
    fun forget(ctx: Context) {
        if (state.value is EcuFlashState.Working) return
        FlashLog.say("the unfinished write is dropped by the driver")
        shelf(ctx).done(); look(ctx); finish()
    }

    @Volatile private var stopAsked = false
    private var session: FlashSession? = null
    private var cable: Cable? = null
    private val lock = Any()

    fun shelf(ctx: Context) = FlashShelf(File(ctx.filesDir, "ecuflash"))

    fun read(ctx: Context) = run(ctx) { app, s ->
        s.connect()
        val rom = s.copy()
        val id = s.version(rom) ?: s.says!!.id
        val name = "${id}_ECU_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.bin"
        val (f, why) = RomStore.of(app).importRom(rom.inputStream(), name)
        EcuFlashState.Copied(s.says!!.id, f ?: throw FlashTrouble("прошивка прочитана, но не сохранилась: $why"))
    }

    /** The trial of [file]: everything but the erase and the write. */
    fun tryOut(ctx: Context, file: File) = run(ctx) { app, s ->
        val rom = file.readBytes()
        // before the ECU is touched at all
        val def = RomStore.of(app).open(file).first?.session?.def ?: throw FlashTrouble("для файла ${file.name} нет описания таблиц")
        s.connect(rom)
        val p = s.plan(file.name, rom)
        s.tryOut(p)
        val (changes, elsewhere) = FlashChanges.of(def, p.copy, p.rom)
        EcuFlashState.Tried(p, changes, elsewhere)
    }

    /** The real write of what has just been tried. */
    fun write(ctx: Context) {
        val p = (state.value as? EcuFlashState.Tried)?.plan ?: return
        run(ctx, stoppable = false) { _, s -> s.write(p); EcuFlashState.Written(p.name, false) }
    }

    /** Goes on with an interrupted write; [back]: the copy instead of the file. */
    fun resume(ctx: Context, back: Boolean) = run(ctx, stoppable = false, fresh = true) { app, s ->
        val name = shelf(app).note()?.name.orEmpty()
        s.resume(back)
        EcuFlashState.Written(name, back)
    }

    /** Works until the first erase. */
    fun stop() { stopAsked = true }

    /** Back to the beginning; the cable is let go. Not while something is being done with it. */
    fun finish() {
        synchronized(lock) { if (state.value is EcuFlashState.Working) return; state.value = EcuFlashState.Working(FlashPhase.CONNECT, 0f, true) }
        Thread({ close(); state.value = EcuFlashState.Idle }, "EcuFlash").start()
    }

    private fun close() {
        runCatching { session?.close() }; session = null
        runCatching { cable?.close() }; cable = null
    }

    private fun run(ctx: Context, stoppable: Boolean = true, fresh: Boolean = stoppable, job: (Context, FlashSession) -> EcuFlashState) {
        val app = ctx.applicationContext
        synchronized(lock) {
            if (state.value is EcuFlashState.Working) return
            state.value = EcuFlashState.Working(FlashPhase.CONNECT, 0f, stoppable)
            stopAsked = false
        }
        EcuFlashService.start(app)
        Thread({
            Thread.currentThread().priority = Thread.MAX_PRIORITY
            FlashLog.to = { SsmTrace.log("ecuflash: $it", keep = true) }
            val wake = (app.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sg:ecuflash")
            runCatching { wake.acquire(60 * 60_000L) }
            val end = try {
                if (fresh || session == null) { close(); cable = open(app); session = session(app, cable!!, stoppable) }
                job(app, session!!).also { FlashLog.say("done: ${said(it)}") }
            } catch (e: Throwable) {
                FlashLog.say("failed: " + generateSequence(e) { it.cause }.take(3).joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" })
                val begun = session?.touched == true || shelf(app).note() != null
                EcuFlashState.Failed(words(e), begun, e is EcuAsleep || e is EcuShut, session?.entered == true)
            } finally {
                runCatching { look(app) }
                runCatching { wake.release() }
            }
            // nothing more to do in this ECU: the loop may have the cable back, and finds it after the ignition
            if (end !is EcuFlashState.Tried) close()
            state.value = end
            EcuFlashService.stop(app)
        }, "EcuFlash").start()
    }

    /** For the log: the class names are shrunk in a release. */
    private fun said(s: EcuFlashState): String = when (s) {
        is EcuFlashState.Copied -> "read"
        is EcuFlashState.Tried -> "trial, ${s.changes.size} changed tables, blocks ${s.plan.blocks.joinToString()}"
        is EcuFlashState.Written -> if (s.back) "written, the copy" else "written"
        else -> "-"
    }

    /** The app's own words as they are; the USB library's never reach the screen. */
    private fun words(e: Throwable): String = when (e) {
        is FlashTrouble -> e.message.orEmpty()
        is OutOfMemoryError -> "не хватает памяти: закройте другие программы"
        is java.io.IOException -> "кабель перестал отвечать по USB: проверьте, как он вставлен"
        else -> "ошибка приложения (${e.javaClass.simpleName}): отправьте журнал"
    }

    private fun session(app: Context, c: Cable, stoppable: Boolean): FlashSession {
        val store = RomStore.of(app)
        var last = 0L
        return FlashSession(c.ways, shelf(app), store::known, { f -> app.assets.open(f.asset).use { it.readBytes() } }, { phone(app) }, { phase, done ->
            val now = android.os.SystemClock.elapsedRealtime()
            val was = state.value as? EcuFlashState.Working
            val free = stoppable && phase != FlashPhase.WRITE && phase != FlashPhase.VERIFY && session?.touched != true && was?.stoppable != false
            // the screen needs no more than a few of the thousands of steps
            if (was == null || was.phase != phase || done >= 1f || now - last > 150) { last = now; state.value = EcuFlashState.Working(phase, done, free) }
        }, { stopAsked })
    }

    /** The phone's charge; a head unit lives off the car and has none. */
    private fun phone(app: Context): Pair<Int?, Boolean> {
        val b = runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        if (b == null || level < 0 || scale <= 0 || !b.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) || HeadUnitSign.headUnit(app)) return null to false
        return level * 100 / scale to (b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    // ---- the cable

    private class Cable(val ways: List<FlashWay>, private val off: () -> Unit) { fun close() = off() }

    private fun kind(d: UsbSerialDriver): FlashPick.Kind {
        val v = d.device.vendorId; val p = d.device.productId
        val name = runCatching { d.device.productName }.getOrNull()
        return when {
            OpenPort2.matches(v, p) -> FlashPick.Kind.OPENPORT2
            OpenPort13.matches(v, p) -> FlashPick.Kind.OPENPORT13
            ScreenLink.isScreen(v) || SensorBoxLink.isArduino(v) || SensorBoxLink.isUnitChip(d) || Slcan.matches(v, p, name) ||
                UsbDeviceRegistry.isWideband(d.device) || d.device.deviceName == SensorBoxLink.lastBoxDevice -> FlashPick.Kind.OTHER
            (Repo.settings.usbKind("%04X:%04X".format(v, p)) ?: 0) > 0 -> FlashPick.Kind.ELM
            else -> FlashPick.Kind.KKL
        }
    }

    private fun open(app: Context): Cable {
        if (Repo.settings.demo) throw FlashTrouble("включено демо: выключите его в настройках")
        if (FirmwareFlasher.state.value is FlashState.Working || EspFlasher.state.value is FlashState.Working) throw FlashTrouble("сейчас прошивается плата: дождитесь конца")
        val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
        val all = kg.forester.sg.service.adapterProber.findAllDrivers(usb).filter { it.ports.isNotEmpty() }
        val answered = SensorBoxLink.ecuAnsweredOn()
        val (name, why) = FlashPick.choose(all.map { d -> d.device.deviceName.let { FlashPick.Cable(it, kind(d), it == (SensorBoxLink.ecuDevice ?: loopHad), it in answered) } })
        val d = all.firstOrNull { it.device.deviceName == name } ?: throw FlashTrouble(why ?: "кабель не найден")
        val id = "%04X:%04X".format(d.device.vendorId, d.device.productId)
        FlashLog.say("cable $id ${kind(d)}")
        var lease: UsbOwnership.Lease? = null
        var off: () -> Unit = {}
        try {
            lease = takeOver(d.device)
            // the ECU's own session time after the loop's last question
            Thread.sleep(500)
            permission(usb, app, d.device)
            val conn = usb.openDevice(d.device) ?: throw FlashTrouble("не удалось открыть кабель: переподключите его")
            val port = d.ports[0]
            off = { runCatching { port.close() }; PortReader.release(port); runCatching { conn.close() } }
            port.open(conn)
            val ways: List<FlashWay> = when (kind(d)) {
                FlashPick.Kind.OPENPORT2 -> {
                    val op2 = OpenPort2(port).also { it.open() }
                    off = { runCatching { op2.close() }; runCatching { conn.close() } }
                    // an ECU that is not on CAN is noticed there at once, the other way round it takes seconds
                    listOf(Op2CanWay(op2), Op2KWay(op2))
                }
                else -> {
                    val op13 = kind(d) == FlashPick.Kind.OPENPORT13
                    val s = Repo.settings
                    val modes = KklTransport.levelsOf(op13)
                    listOf(SerialWay(port, modes[(if (!op13 && s.kklLevels >= 0) s.kklLevels else s.kklLines(id) ?: 0).mod(modes.size)]))
                }
            }
            return Cable(ways) { off(); free(d.device, lease) }
        } catch (e: Throwable) { off(); free(d.device, lease); throw e }
    }

    /**
     * The cable from the ECU loop, and the ECU left quiet: one streaming with nobody to stop it talks over every question of ours.
     * The loop sees [busy] and lets go by itself, over Bluetooth and Wi-Fi too; a connection that does not is closed under it.
     */
    private fun takeOver(d: UsbDevice): UsbOwnership.Lease {
        var lease: UsbOwnership.Lease? = null
        EcuLink.holdStream(true)
        try {
            val quiet = runBlocking { withTimeoutOrNull(3000) { EcuLink.use { it.stopStream() } } }
            if (quiet == false) FlashLog.say("the ECU keeps streaming")
            val began = System.currentTimeMillis()
            var asked = false
            UsbDeviceRegistry.ownership.reserve(d.deviceName, UsbDeviceRegistry.FLASH, interrupt = false)
            while (true) {
                if (lease == null) lease = UsbDeviceRegistry.claim(d, UsbDeviceRegistry.FLASH)
                if (lease != null && EcuLink.client == null && EcuLink.obd == null && EcuLink.ssm1 == null) return lease
                val waited = System.currentTimeMillis() - began
                if (waited > 5000 && !asked) { asked = true; UsbDeviceRegistry.ownership.reserve(d.deviceName, UsbDeviceRegistry.FLASH, interrupt = true) }
                if (waited > 13_000) throw FlashTrouble("опрос блока не отпустил кабель: переподключите его и попробуйте ещё раз")
                Thread.sleep(100)
            }
        } catch (e: Throwable) { lease?.close(); throw e } finally { EcuLink.holdStream(false) }
    }

    private fun free(d: UsbDevice, lease: UsbOwnership.Lease?) {
        lease?.close()
        UsbDeviceRegistry.ownership.unreserve(d.deviceName, UsbDeviceRegistry.FLASH)
    }

    private fun permission(usb: UsbManager, app: Context, d: UsbDevice) {
        if (usb.hasPermission(d)) return
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(d, PendingIntent.getBroadcast(app, 8, Intent("kg.forester.sg.FLASH_USB").setPackage(app.packageName), flags))
        val until = System.currentTimeMillis() + 20_000
        while (!usb.hasPermission(d)) {
            if (System.currentTimeMillis() > until) throw FlashTrouble("нет доступа к кабелю: в окне Android поставьте галочку и нажмите «ОК», потом повторите")
            Thread.sleep(200)
        }
    }
}
