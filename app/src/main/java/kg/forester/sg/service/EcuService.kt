package kg.forester.sg.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kg.forester.sg.MainActivity
import kg.forester.sg.R
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.afterLinkLoss
import kg.forester.sg.data.lhNow
import kg.forester.sg.data.Repo
import kg.forester.sg.addons.AddonRuntimes
import kg.forester.sg.addons.Addons
import kg.forester.sg.addons.GpsRate
import kg.forester.sg.addons.ModuleHost
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.Elm327
import kg.forester.sg.ssm.ElmCanTransport
import kg.forester.sg.ssm.ElmKLineTransport
import kg.forester.sg.ssm.CanObd
import kg.forester.sg.ssm.ElmObd
import kg.forester.sg.ssm.KklTransport
import kg.forester.sg.ssm.Obd2
import kg.forester.sg.ssm.ObdLink
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RrParam
import org.json.JSONObject
import kg.forester.sg.ssm.UsbStreams
import kg.forester.sg.ssm.OpenPort13
import kg.forester.sg.ssm.Op2CanTransport
import kg.forester.sg.ssm.Op2KLineTransport
import kg.forester.sg.ssm.OpenPort2
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ssm.SsmTransport
import kg.forester.sg.ssm.toHex
import kg.forester.sg.ssm.TcuParams
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ssm.LockState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Stock KKL chips plus the Tactrix cables: OpenPort 2.0 (CDC-ACM) and OpenPort 1.3 (FTDI), both with their own ids. */
internal val adapterProber = UsbSerialProber(UsbSerialProber.getDefaultProbeTable().apply {
    OpenPort2.PIDS.forEach { addProduct(OpenPort2.VID, it, CdcAcmSerialDriver::class.java) }
    OpenPort13.PIDS.forEach { addProduct(OpenPort13.VID, it, FtdiSerialDriver::class.java) }
    // CANable / CANtact with the slcan firmware: a sports ECU's dash CAN
    addProduct(0xAD50, 0x60C4, CdcAcmSerialDriver::class.java)
    addProduct(0x16D0, 0x117E, CdcAcmSerialDriver::class.java)
})

/** Shared access to the ECU for one-off requests (DTC read/clear) between poll cycles. */
object EcuLink {
    val mutex = Mutex()
    @Volatile var client: SsmClient? = null
    /** Set instead of [client] while the car is read over standard OBD-II. */
    @Volatile var obd: Obd2? = null
    /** Set instead of [client] while a pre-1999 unit is read over SSM1. */
    @Volatile var ssm1: kg.forester.sg.ssm.SsmP1Client? = null
    /**
     * A background job asking requests of its own on this client between the poll's (RomProbeJob): meanwhile the poll goes
     * by plain requests, not the stream. Each of the job's requests would stop the stream, which then stayed silent until
     * the poll's 1.5 s wait ran out and was restarted only to be stopped again.
     */
    @Volatile var sideReads: SsmClient? = null

    /** The stream is not started, and a running one is ended by the next plain request, until then ([kg.forester.sg.data.Mono]). */
    @Volatile private var streamHeldUntil = 0L
    val streamHeld: Boolean get() = kg.forester.sg.data.Mono.ms() < streamHeldUntil

    /**
     * The system's installer is about to end this process ([on]), or did not after all: an ECU left streaming goes on
     * with nobody asking till the ignition is off (MM4VK3FK after an update, 2026-12-25 18:19:03, with the stream those
     * lamps light on). Plain requests meanwhile, for [INSTALL_HOLD_MS] at most.
     */
    fun holdStream(on: Boolean) { streamHeldUntil = if (on) kg.forester.sg.data.Mono.ms() + INSTALL_HOLD_MS else 0L }

    /**
     * The process is dying of a crash: one stop to a streaming ECU, on a thread of its own and waited for [maxMs] at most.
     * Takes no lock of the link (the thread that held it may be the one that died).
     */
    fun stopStreamOnCrash(maxMs: Long = 300L) {
        val kl = client?.transport as? kg.forester.sg.ssm.KLineTransport ?: return
        if (!kl.streaming) return
        holdStream(true)
        Thread({ runCatching { kl.stopUnlocked() } }, "stream-stop").apply { isDaemon = true; start(); join(maxMs) }
    }

    private const val INSTALL_HOLD_MS = 180_000L

    suspend fun <T> use(block: (SsmClient) -> T): T? = mutex.withLock {
        val c = client ?: return@withLock null
        runCatching { block(c) }.getOrNull()
    }
}

class EcuService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** The add-ons' background work (Настройки → «Дополнения»): on ones started, switched-off ones stopped. */
    private val modules = ModuleHost(scope, Addons::isOn) { SsmTrace.log(it, keep = true) }
    private val faultWatch = FaultWatch()
    private val codeWatch = CodeWatch()
    /** The look at the codes going on beside the stream, and the units it asks (the gearbox's null: not asked). */
    private val codeParts = CodeParts()
    private var codeUnits: Pair<EcuInit, EcuInit?>? = null
    @Volatile private var pollJob: Job? = null
    private val knock by lazy { KnockWatch(this) }
    private val guard = EngineGuard()
    private val tracker by lazy { TripTracker(this) { knock.reset(it); guard.newTrip(it) } }
    private val battery by lazy { BatteryMonitor(this) }
    private var mafDropLogged = false
    private var tcuAddrs: IntArray? = null
    /** The remembered SSM1 car stayed silent: the next connection is an ordinary SSM2 one (its probe finds the old unit again). */
    private var ssm1Skip = false
    private var tcuNextTryMs = 0L
    private var tcuMisses = 0
    private var tcuAnswered = false
    private var tcuAtfOnly = false
    /** This connection's TCU let requests with 0x6A pass (see [pollTcu]): left out after a new init too. */
    private var tcuNoFwd = false
    /** The engine unit's init when it runs the transmission too (see [TcuParams.inEngine]): asked there, never at 0x18 again. */
    private var tcuInEngine: EcuInit? = null
    private var logger: CsvLogger? = null
    /** The defogger button's own file, next to [logger] (DefogLog, uxfix #19). */
    private var defogLogger: CsvLogger? = null
    private var handLogger: CsvLogger? = null
    private val logRun = LogRun()
    private val logSettle = LogSettle()

    /** For a switch of the unit's source, which may end the app: the trip, the fuel count and the CSV written now. */
    private val saveDrive: () -> Unit = {
        tracker.saveNow()
        logger?.flush()
        defogLogger?.flush()
        handLogger?.flush()
    }

    private fun closeLogs() { logger?.close(); logger = null; defogLogger?.close(); defogLogger = null; Repo.defogLogFile.value = null
        handLogger?.close(); handLogger = null; HandLog.file.value = null }

    /** [l] for this sample: kept, begun anew when the columns changed (and [settled], see [LogSettle]), or closed when not [wanted]. */
    private fun logFile(l: CsvLogger?, wanted: Boolean, extras: List<RrParam>?, settled: Boolean, suffix: String, onNew: (CsvLogger) -> Unit): CsvLogger? {
        if (!wanted || extras == null) { l?.close(); return null }
        if (l != null && !l.clockMoved() && (!settled || l.extras == extras && l.columns.map { it.key } == LogColumns.enabled().map { it.key } &&
            l.fullNames == Repo.settings.logFullNames)) return l
        l?.close()
        return CsvLogger(this, extras, suffix).also(onNew)
    }
    private var triedHostFix = false
    /** elapsedRealtime of the last successful USB claim: used to hint «перевоткните кабель» after the cable was just working. */
    @Volatile private var lastHadCableMs = 0L
    /**
     * Consecutive USB write timeouts across pollLoop iterations: Evgen's Forester 2007 (9DMUWJ8K, sprd ums512,
     * beta3 log of 2026-11-16) had 476 `SerialTimeoutException: Error writing 6 bytes after 1022msec` in a row
     * after an ACC off/on, the FTDI endpoint wedged on this head unit's OTG controller. Each iteration closes
     * and reopens the port but the USB connection itself needs a reset to unstick.
     *
     * From [WRITE_TIMEOUT_STREAK] timeouts in a row the pass ends with [resetUsb], before the port is closed:
     *   1. FTDI: a soft reset by vendor control requests (purge RX, purge TX, reset SIO). The device keeps its
     *      address, so Android does not ask for the USB permission again.
     *   2. Any chip (the first passes of one with no soft reset, an FTDI that refused it): the standard
     *      CLEAR_FEATURE(ENDPOINT_HALT) on the bulk endpoints, the address kept too.
     *   3. From [WRITE_TIMEOUT_HARD_RESET] on, or when the chip refuses the control requests:
     *      `UsbDeviceConnection.resetDevice()`, a bus reset. On some kernels the device comes back under a new
     *      address and Android asks for the permission again, so it is the last resort. See [usbResetPlan].
     *
     * Back to 0 when the ECU answers its init through the cable, after a non-timeout error on an open port, and after a
     * bus reset. A port that fails to open is [openFailures]' and leaves the streak as it is.
     */
    private var writeTimeoutStreak = 0
    /** The order the serial devices are tried in (see [UsbPick]), and the ones the last pick had. */
    private val usbPick = UsbPick()
    /** When a USB device may be asked for: the system's own window goes first. */
    private val usbAsk = UsbAsk()
    private var pickedFrom: Map<String, Boolean> = emptyMap()
    /**
     * The USB device open now and those an ECU init came through in this run, by vid:pid (a device re-enumerated after
     * ACC off/on or a bus reset gets a new path but stays the same cable): never passed over, see UsbPick.
     */
    @Volatile private var openDevice: String? = null
    private val ecuDevices = java.util.Collections.synchronizedSet(HashSet<String>())
    /** A chip that fails usb-serial's open() itself, before any session: retries, bus resets and a growing pause. */
    private val openFailures = UsbOpenFailures()
    /** Another app on the same cable (see [UsbTaken]). */
    private val usbTaken = UsbTaken()
    /** Losses in the stream-start and early windows below: blamed on the ROM at the second, see [UsbBlame]. */
    private val streamBlame = UsbBlame()
    private val earlyBlame = UsbBlame()
    /**
     * ROMs whose fast-poll start lost the USB device until the service restarts (not saved: one bad moment must not
     * cost the stream for good). Alexey's Xiaomi 21081111RG on Android 14 (2026-11-17): «USB get_status request
     * failed» 1.5 s after the 110-byte A8 01 request and before any frame, the device gone, and every reconnect
     * started the stream and lost the device again. Only an error between the stream start and its first frame
     * counts (see [streamInitAtMs]); a cable pulled or a head unit asleep later is not the stream's fault.
     */
    private val usbGuiltyRoms = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    )
    /** ROM of this connection's ECU, null until its init: the error handler marks this one. */
    @Volatile private var activeRomId: String? = null
    /** elapsedRealtime of the last stream start still waiting for its first frame, 0 otherwise. */
    @Volatile private var streamInitAtMs = 0L
    /** elapsedRealtime of this connection's ECU init, 0 before it: a USB loss soon after it is the long requests' (see [earlyUsbLoss]). */
    @Volatile private var ecuInitAtMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    /** After ACC sleep: GPS again (it often stalls) and the dashboard on screen if the driver wants it. */
    private val wakeWatch by lazy {
        WakeWatch(this, onSleptWake = {
            // an adapter that wakes with the car is still booting: tries from the start, not after the last sleep's pause
            Repo.autoBtPause.reset()
            kg.forester.sg.data.DeviceTier.newSession()
            // the SensorBox may have dropped off with the USB in the sleep: every device is asked again
            SensorBoxLink.wake()
        }) { why ->
            scope.launch(Dispatchers.Main) {
                runCatching { startGps() }
                // the head unit's launcher comes up on the same wake: let it settle before covering it
                delay(3000)
                WakeWatch.openApp(this@EcuService, why)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val createdAt = android.os.SystemClock.uptimeMillis()
        kg.forester.sg.RunTrail.note("service: create")
        up = true
        Repo.init(this)
        // first: the system gives a started service a few seconds for it, and a weak unit may spend them on what follows
        startInForeground()
        SsmTrace.init(this)
        AudioWatch.start(this)
        kg.forester.sg.service.audio.SourceSwitch.saveDrive = saveDrive
        // a log that did not go last time (only if the upload is on, the address is known and the limits allow)
        LogUpload.auto(this, "start", onlyPending = true)
        // a log the person sent by the button that didn't go (Роман, 2026-11-21: «Журнал отправил», nothing came)
        LogUpload.retryKept(this)
        // and again soon, or the moment a network comes up (LogUpload.KeptRetry)
        scope.launch { LogUpload.keepRetrying(this@EcuService) }
        // the open folder for own RomRaider files, there from the first start for a file manager to find
        Thread { kg.forester.sg.data.EcuDefs.prepareFolder(this) }.start()
        Alerts.init(this)
        // «Дополнения»: each add-on's background work starts here when it is on, in the order it always had (see AddonRuntimes)
        modules.add(AddonRuntimes.motion(this))
        // the USB devices an ECU has answered on: the cable, never a board for the firmware update (FirmwareFlasher.chooseBoard)
        scope.launch { Repo.link.collect { if (it == LinkState.CONNECTED) SensorBoxLink.noteEcuAnswered() } }
        scope.launch { linkLossWatch() }
        modules.add(AddonRuntimes.tpms(this))
        startGps()
        battery // restore the last battery readings for the UI right away
        guard.analyzer = RulesHost.create(this)
        guard.ctx = applicationContext
        modules.add(AddonRuntimes.voice(this))
        modules.add(AddonRuntimes.voiceAlerts(this))
        Fyt.bind(this) // the core's: the unit's source and volume for the voice alerts too, not only the media
        modules.add(AddonRuntimes.media(this))
        modules.add(AddonRuntimes.video(this))
        pollJob = scope.launch { pollLoop() }
        (getSystemService(Context.USB_SERVICE) as UsbManager).let { usb ->
            modules.add(AddonRuntimes.sensorBox { s ->
                RelayEngine.start(s)
                SensorBoxLink.start(s, usb, { SensorBoxLink.drivers(usb).let { it + unknownSerial(usb, it).filterNot(::isUnitChip) } },
                    { isOp2(it) || isOp13(it) || isCanable(it) }) { requestUsbPermission(usb, it) }
            })
            modules.add(AddonRuntimes.screen { s -> ScreenLink.start(s, this, usb) { requestUsbPermission(usb, it) } })
            modules.add(AddonRuntimes.wideband { s -> InnovateLink.start(s, usb) { requestUsbPermission(usb, it) } })
            kg.forester.sg.addons.BoxRelease.afterCrash(scope, usb) // «SensorBox» switched off by a session a crash cut short
        }
        modules.watch(CoroutineScope(scope.coroutineContext + Dispatchers.Main), Addons.state.map { it.on })
        // the content packs the screen needs now (the body of the car shown): fetched by themselves, see AutoPacks
        kg.forester.sg.packs.AutoPacks.start(this, scope)
        // the runs and the map want every GPS fix the receiver gives, the rest once a second
        scope.launch(Dispatchers.Main) { Addons.state.map { GpsRate.ms(it.on) }.distinctUntilChanged().drop(1).collect { startGps() } }
        wakeWatch.start(scope)
        FloatWidgets(this).start(scope)
        // a phone out of the car has lost the link and nothing else: it went on about the head unit draining the battery
        if (kg.forester.sg.data.AlertKinds.fits("headUnitOn", kg.forester.sg.isPhone(this))) scope.launch { headUnitWatch() }
        scope.launch(Dispatchers.Main) {
            while (isActive) { delay(30_000); runCatching { gpsWatchdog() }; runCatching { Voice.ensure(this@EcuService) } }
        }
        scope.launch {
            while (isActive) {
                Housekeeping.run(this@EcuService, Repo.logFile.value, Repo.defogLogFile.value, HandLog.file.value)
                // a head unit keeps the screen alive for days: look for a new version from here too
                runCatching { kg.forester.sg.data.Updater.checkDaily(this@EcuService) }
                delay(3600_000)
            }
        }
        // all of this runs on the main thread, and Android gives a foreground service 20 s for it before an ANR
        val took = android.os.SystemClock.uptimeMillis() - createdAt
        if (took >= 1000) SsmTrace.log("service: onCreate took $took ms", keep = true)
    }

    private var commands = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // the first command, and a restart by Android itself (no intent: the sticky service after its process was killed)
        if (commands++ == 0 || intent == null || flags != 0) {
            val how = if (intent == null) "restarted by Android after its process died" else intent.action ?: "plain"
            kg.forester.sg.RunTrail.note("service: start, $how, flags $flags")
            SsmTrace.log("service: start, $how, flags $flags", keep = true)
        }
        when (intent?.action) {
            ACTION_RESET_TRIP -> scope.launch { tracker.resetTrip() }
            ACTION_START_GPS -> { startGps(); Voice.start(this) }
            ACTION_RELEASE -> releaseAdapter()
            ACTION_RECONNECT -> reconnectAdapter()
            // the notification's «Выход» in the middle of a write would leave the ECU half erased
            ACTION_EXIT -> if (!kg.forester.sg.ecuflash.EcuFlash.writing) {
                kg.forester.sg.RunTrail.note("exit by the user (notification)")
                exitRequested.tryEmit(Unit)
                stopService(Intent(this, PlayerService::class.java))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        kg.forester.sg.RunTrail.note("service: task removed")
        super.onTaskRemoved(rootIntent)
    }

    private var trimLevel = 0

    /** Memory running short: the steps before Android's low-memory killer, for a death that follows them. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level != trimLevel && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            kg.forester.sg.RunTrail.note("service: memory trim level $level")
            // the window may be gone (the service alone): the voice model is the service's to give back
            Speech.trim(critical = kg.forester.sg.ui.MemoryTrim.critical(level))
        }
        trimLevel = level
    }

    override fun onLowMemory() {
        super.onLowMemory()
        kg.forester.sg.RunTrail.note("service: low memory")
        SsmTrace.log("service: low memory", keep = true)
    }

    override fun onDestroy() {
        kg.forester.sg.RunTrail.note("service: destroyed")
        up = false
        SsmTrace.log("service: destroyed", keep = true)
        wakeWatch.stop()
        // a new service may have put its own there already
        if (kg.forester.sg.service.audio.SourceSwitch.saveDrive === saveDrive) kg.forester.sg.service.audio.SourceSwitch.saveDrive = null
        kg.forester.sg.service.audio.AudioPlatforms.letGo()
        scope.launch { tracker.shutdown() }
        closeLogs()
        scope.cancel()
        runCatching { btConnecting?.close() }
        modules.stopAll()
        Motion.stop()
        Voice.stop(wait = false) // the speech model's memory back; the next start of the service loads it again
        stopGps()
        super.onDestroy()
    }

    /** Lets another app have the adapter: polling stops and the session's finally closes the cable or socket. */
    private fun releaseAdapter() {
        if (Repo.adapterReleased.value || Repo.settings.demo) return
        Repo.adapterReleased.value = true
        val job = pollJob
        scope.launch {
            job?.cancel()
            // a Bluetooth connect() blocks for up to 20 s and knows nothing of the cancel: closing its socket ends it, or
            // the other app would wait for the adapter all that time
            runCatching { btConnecting?.close() }
            job?.join()
            if (!Repo.adapterReleased.value) return@launch
            SsmTrace.log("adapter released for another app")
            Repo.link.value = LinkState.NO_CABLE
            Repo.adapterFound.value = ""
            Repo.linkMessage.value = "Адаптер свободен для другой программы (BTSSM и т. п.). Подключиться снова: нажмите значок связи вверху"
            // the last values must not stay on the screen as if they were live
            Repo.live.value = EcuSnapshot()
            Repo.shift.value = kg.forester.sg.data.ShiftNow()
            Repo.tcu.value = null
            chartsEnd()
            Repo.ecuRate.reset(); Repo.tcuRate.reset()
            refreshNotification()
        }
    }

    /**
     * A failing poll writes no null: it counts failures and, in the end, sets NO_ECU, and the last reading stays in
     * [Repo.live]. So two seconds after the link leaves CONNECTED the values are wiped here (as releasing the adapter does),
     * and the screens, which then have nothing, show dashes and say «нет связи».
     */
    private suspend fun linkLossWatch() {
        val loss = kg.forester.sg.data.LinkLoss()
        while (scope.isActive) {
            if (loss.due(Repo.link.value, kg.forester.sg.data.Mono.ms(), Repo.linkHoldUntil.value)) {
                SsmTrace.log("link lost for ${kg.forester.sg.data.LINK_LOSS_MS} ms: values cleared")
                clearLive()
            }
            Repo.stale.value = Repo.sampleAge.stale(kg.forester.sg.data.Mono.ms())
            delay(250)
        }
    }

    /**
     * The values were wiped: an empty reading ends the charts' lines too. Up to 1.0-beta27 their legends and end dots kept
     * the last one («14.1») for ever, beside cards that said «—». And dashes are not old ([kg.forester.sg.data.SampleAge]).
     */
    private fun chartsEnd() {
        Repo.history.add(EcuSnapshot())
        Repo.tcuHistory.add(TcuSnapshot())
        Repo.sampleAge.lost()
        Repo.stale.value = false
    }

    private fun clearLive() {
        Repo.live.value = EcuSnapshot()
        // the cable lost at full revs: up to beta36 the edges went on flashing until the next sample
        Repo.shift.value = kg.forester.sg.data.ShiftNow()
        Repo.tcu.value = null
        // what the guard and the trip show of the moment, and the SSM values, go with it; totals and latches stay
        Repo.guard.value = Repo.guard.value.afterLinkLoss()
        Repo.trip.value = Repo.trip.value.afterLinkLoss()
        Repo.rrValues.value = emptyMap()
        kg.forester.sg.data.RrAge.clear()
        chartsEnd()
    }

    private fun reconnectAdapter() {
        usbAsk.again()
        if (!Repo.adapterReleased.value) return
        Repo.adapterReleased.value = false
        Repo.autoBtPause.reset()
        val old = pollJob
        scope.launch {
            old?.join()
            // given away again meanwhile: the release found only the old job to stop, and the new one would take the cable
            // back from the other app. Looked at once more after the start: the release reads [pollJob] after its flag
            if (Repo.adapterReleased.value) return@launch
            pollJob = scope.launch { pollLoop() }
            if (Repo.adapterReleased.value) { pollJob?.cancel(); return@launch }
            refreshNotification()
        }
    }

    /** A phone or tablet with no adapter, the screen off and no charger: GPS and the search paused (see [IdlePolicy]). */
    private val idle = IdlePolicy()

    /** No adapter in this round of the search: idle or not (see [IdlePolicy]); true while idle. */
    private suspend fun idleRound(usb: UsbManager): Boolean {
        // the phone is in a car (Android Auto): dark and in a pocket, the search goes on
        if (kg.forester.sg.data.AutoDisplay.session) { adapterThere(); return false }
        val change = idle.round(android.os.SystemClock.elapsedRealtime(), HeadUnitSign.headUnit(this), DeviceNow.interactive(this),
            DeviceNow.charging(this), runCatching { usb.deviceList.isNotEmpty() }.getOrDefault(false))
        if (change == true) {
            SsmTrace.log("idle: no adapter for ${IdlePolicy.AFTER_MS / 60_000} min on a phone/tablet, the screen off, no charger: " +
                "GPS and the adapter search paused until the screen, a charger or USB", keep = true)
            kotlinx.coroutines.withContext(Dispatchers.Main) { runCatching { stopGps() } }
        } else if (change == false) idleOver("the screen, a charger or USB")
        return idle.on
    }

    /** Out of idle: GPS again. */
    private suspend fun idleOver(why: String) {
        SsmTrace.log("idle over ($why): GPS and the adapter search again", keep = true)
        kotlinx.coroutines.withContext(Dispatchers.Main) { runCatching { startGps() } }
    }

    /** An adapter is there (a cable, a wireless session): never idle. */
    private suspend fun adapterThere() {
        val was = idle.on
        idle.adapter()
        if (was) idleOver("an adapter")
    }

    private suspend fun pollLoop() {
        val usb = getSystemService(Context.USB_SERVICE) as UsbManager
        var noCableSince = System.currentTimeMillis()
        while (scope.isActive) {
            val s = Repo.settings
            // the ECU's ROM is being read or written: no question to it, no search for another adapter, no USB reset
            if (kg.forester.sg.ecuflash.EcuFlash.busy) {
                Repo.link.value = LinkState.NO_ECU
                Repo.linkMessage.value = if (kg.forester.sg.ecuflash.EcuFlash.pending.value) "Запись прошивки в блок не закончена: откройте «Прошивки»" else "Идёт работа с прошивкой блока: опрос на паузе"
                delay(1000)
                continue
            }
            if (s.demo) { demoLoop(); continue }
            if (Repo.linkDemo.value) {
                Repo.adapterFound.value = "Демо Link: CANable не нужен"
                kg.forester.sg.ssm.LinkDemo().use { canSession(it, 500) { Repo.linkDemo.value } }
                linkDemoLpgOff()
                continue
            }
            SsmTrace.enabled = s.traceEnabled
            SsmTrace.polling = false
            if (callPause()) {
                Repo.link.value = LinkState.NO_ECU
                Repo.linkMessage.value = "Идёт звонок: связь с ЭБУ на паузе, чтобы собеседник вас слышал"
                delay(1000)
                continue
            }
            tracker.tick(System.currentTimeMillis())
            // per connection: an error before this one's ECU init is not the previous ROM's or its stream's
            activeRomId = null
            streamInitAtMs = 0L
            ecuInitAtMs = 0L
            val kind = s.adapter
            when (kind) {
                "elm_bt" -> { bluetoothSession(s.btAddress, s.btName); delay(pauseAfterElm(3000)); continue }
                "mt_bt" -> { bluetoothSession(s.btAddress, s.btName, multitronics = true); delay(3000); continue }
                "elm_wifi" -> { wifiSession(explicit = true); delay(3000); continue }
                // a CAN adapter on Bluetooth or Wi-Fi (RealDash CAN, GVRET); on USB it is found below
                "canable" -> if (kg.forester.sg.data.CanConfig.transport != "usb") { canRemoteSession(); delay(2000); continue }
            }
            val all = adapterProber.findAllDrivers(usb) + unknownSerial(usb, adapterProber.findAllDrivers(usb))
            logUsbDevices(usb, all)
            // the SensorBox (an Arduino next to the cable) and devices still being asked whether they are it
            // a head unit's own serial chip is no cable at all, one whose writes kept timing out goes after the others (see UsbPick)
            usbPick.seen(all.map { it.device.deviceName }.toSet())
            val drivers = usbPick.order(SensorBoxLink.forEcu(all).filterNot(::isUnitChip), { it.device.deviceName }, ::isUnitChip)
            pickedFrom = drivers.filter { takes(kind, it) }.associate { it.device.deviceName to isUnitChip(it) }
            val driver = pickDriver(kind, drivers)
            // a serial chip is plugged in and the loop may not have it: say why, once per change («не видит адаптер»
            // with a [serial] CH340 in the list and no session line)
            val kept = if (driver != null) "" else all.mapNotNull { d -> (if (isUnitChip(d)) "a head unit's own chip" else SensorBoxLink.whyNotForEcu(d))?.let { "%04X:%04X %s".format(d.device.vendorId, d.device.productId, it) } }.joinToString("; ")
            if (kept != lastKept) { lastKept = kept; if (kept.isNotEmpty()) SsmTrace.log("USB serial not for the ECU loop: $kept", keep = true) }
            // no CANable on USB: a SensorBox with CAN (an ESP32-S3, firmware 6+) takes its place. Its CAN is switched on by
            // hand, so it goes before a USB serial chip that would only be asked what protocol it speaks (CanLinks); a
            // protocol picked by hand keeps that chip
            val unknownChip = driver != null && !isCanable(driver) && kg.forester.sg.data.CanConfig.protocol == "auto"
            if ((driver == null || unknownChip) && kind == "canable" && kg.forester.sg.data.BoxCanBus.available()) {
                Repo.adapterFound.value = "SensorBox → CAN (${kg.forester.sg.data.BoxCan.speedTitle(kg.forester.sg.data.BoxCan.cfg.value.kbit)})"
                boxCanSession()
                delay(500)
                continue
            }
            if (driver == null) {
                openFailures.gone()
                if (!triedHostFix && System.currentTimeMillis() - noCableSince > 8000) {
                    triedHostFix = true
                    forceUsbHostMode()
                }
                // a phone or tablet out of the car: no search, no GPS, until the screen, a charger or USB (IdlePolicy)
                if (idleRound(usb)) {
                    Repo.link.value = LinkState.NO_CABLE
                    Repo.adapterFound.value = ""
                    Repo.linkMessage.value = "Ожидаю адаптер: поиск на паузе, пока экран выключен и телефон не заряжается"
                    UsbArrival.waitFor(5000)
                    continue
                }
                // nothing on USB: a Wi-Fi ELM327 we are connected to, then a paired Bluetooth one. Not on a line that is
                // another device's: an ELM's init goes out on the K-line, it cannot only listen
                if (kind == "auto" && !s.lineShared) {
                    if (wifiSession(explicit = false) || autoBluetooth()) { adapterThere(); delay(pauseAfterElm(1000)); continue }
                }
                Repo.link.value = LinkState.NO_CABLE
                Repo.adapterFound.value = ""
                val other = drivers.firstOrNull()
                val base = when {
                    kind == "auto" -> "Адаптер не найден: подключите USB-кабель или Wi-Fi/Bluetooth-адаптер " +
                        "(Bluetooth сначала сопрягите в настройках Android)"
                    other != null && kind == "op2" -> "Найден KKL-кабель, а в настройках выбран OpenPort 2.0"
                    other != null -> "Найден OpenPort 2.0: выберите его в Настройки → Машина и адаптер → Адаптер (или «Авто»)"
                    kind == "op2" -> "OpenPort 2.0 не найден"
                    kind == "canable" && usb.deviceList.values.any { kg.forester.sg.ssm.Slcan.isCandleLight(it.vendorId, it.productId) } ->
                        "CANable с прошивкой candleLight: приложение работает с прошивкой slcan (как RealDash). Перепрошейте адаптер на slcan"
                    kind == "canable" -> "CAN-адаптер не найден: подключите его к USB магнитолы (CANable, RealDash CAN, GVRET; " +
                        "не ответивший ни по одному протоколу спрошу снова через 20 с, или выберите протокол вручную)"
                    kind == "elm_usb" -> "USB-адаптер ELM327 не найден"
                    else -> "Кабель KKL не найден (если он подключён — «Отправить журнал»: в журнале коды всех USB-устройств)"
                }
                // the cable worked a moment ago and now the system doesn't see it: it is often the head unit's OTG that
                // stayed in device mode after the ignition cycle (Evgen, Ego 2026-11-17 in TG). The pollLoop keeps looking
                // every 2 s on its own; the hint is for the person at the screen
                val sinceCable = android.os.SystemClock.elapsedRealtime() - lastHadCableMs
                val recent = lastHadCableMs > 0L && sinceCable in 0..300_000L
                // a Bluetooth adapter was found but drops the link: that, not «не найден», until the next try
                val dropping = btDropNote?.second?.takeIf { kind == "auto" && !s.lineShared }
                Repo.linkMessage.value = if (dropping != null) dropping else if (recent)
                    "$base. Был подключён и пропал: магнитола могла перезагрузиться с зажиганием. Перевоткните кабель или попробуйте другой USB-порт"
                else base
                UsbArrival.waitFor(2000)
                continue
            }
            noCableSince = System.currentTimeMillis()
            adapterThere()
            // next no-cable gap gets its own OTG host-mode shove: a user who cycles the ignition hourly needs it each time
            triedHostFix = false
            if (!usb.hasPermission(driver.device)) {
                Repo.link.value = LinkState.NO_PERMISSION
                Repo.linkMessage.value = "Нет доступа к USB-кабелю: в окне Android поставьте галочку и нажмите «ОК». " +
                    "Окна нет: подождите полминуты или отключите и снова подключите кабель"
                requestUsbPermission(usb, driver.device)
                delay(1000)
                continue
            }
            usbAsk.granted(driver.device.deviceName, android.os.SystemClock.elapsedRealtime())?.let {
                SsmTrace.log("usb: %04X:%04X $it".format(driver.device.vendorId, driver.device.productId), keep = true)
            }
            if (!SensorBoxLink.claimForEcu(driver)) { delay(500); continue }
            Repo.link.value = LinkState.CONNECTING
            val conn = runCatching { usb.openDevice(driver.device) }.getOrNull()
            if (conn == null) {
                SensorBoxLink.releaseEcu()
                delay(2000); continue
            }
            val port = driver.ports[0]
            // the port first: its close cancels the request the reader is parked on (see PortReader), a bare
            // connection close would free the device under it
            SensorBoxLink.ecuLease?.interrupt = { runCatching { port.close() }; runCatching { conn.close() }; Unit }
            if (SensorBoxLink.ecuLease?.permitted != true) {
                conn.close(); SensorBoxLink.releaseEcu(); continue
            }
            // the device path too: a new one after a hub event tells a re-enumerated device from a stale one
            openDevice = "%04X:%04X".format(driver.device.vendorId, driver.device.productId)
            SsmTrace.log("=== ${driver.javaClass.simpleName} %04X:%04X ${driver.device.deviceName}, адаптер $kind, шина ${s.bus}"
                .format(driver.device.vendorId, driver.device.productId))
            // the USB connection's native side is where a crash without a Java trace may come from: its open and close in
            // the trail, so the next start shows whether a run ended in between
            // the same cable reopened every few seconds (a silent ECU) is told once a minute, not 40 lines of it
            val usbNoted = usbTrail.due(driver.device.deviceName, android.os.SystemClock.elapsedRealtime())
            if (usbNoted) kg.forester.sg.RunTrail.note("usb: open %04X:%04X ${driver.device.deviceName}".format(driver.device.vendorId, driver.device.productId))
            var op2: OpenPort2? = null
            var streams: UsbStreams? = null
            var resetUsbBeforeClose = false
            var portOpen = false
            var openStep: UsbOpenFailures.Step? = null
            var takenPauseMs = 0L
            try {
                port.open(conn)
                portOpen = true
                openFailures.opened()
                lastHadCableMs = android.os.SystemClock.elapsedRealtime()
                val id = "%04X:%04X".format(driver.device.vendorId, driver.device.productId)
                when {
                    isCanable(driver) -> {
                        Repo.adapterFound.value = "USB $id → CANable (slcan)"
                        canableSession(port)
                    }
                    // the CAN adapter picked by hand, on a chip that is not the CANable's: RealDash CAN, GVRET or slcan
                    kind == "canable" && !isOp2(driver) && !isOp13(driver) -> canUsbSession(port, driver, id)
                    isOp2(driver) -> {
                        Repo.adapterFound.value = "USB $id → OpenPort 2.0"
                        op2 = OpenPort2(port).also { it.open() }
                        SsmTrace.log("OpenPort firmware ${op2.firmware}")
                        session(obd = { CanObd(openOp2(op2, false), "OpenPort 2.0") }) { kline -> openOp2(op2, kline) }
                    }
                    isOp13(driver) -> {
                        Repo.adapterFound.value = "USB $id → OpenPort 1.3"
                        session(klineOnly = true, obd = { kklObd(port) }) { _ -> KklTransport(port, openPort13 = true).also { it.open(s.kklLines(id) ?: 0) } }
                    }
                    else -> {
                        // a bare KKL cable or an ELM327 behind the same USB chip: ask, and remember the answer
                        val baud = when (kind) {
                            "kkl" -> 0
                            "elm_usb" -> UsbStreams.probeElm(port) ?: 0
                            // another device on the K-line: no AT probe at 38400 (its bytes go out on the line), a KKL
                            // cable that only listens
                            else -> if (s.lineShared) 0 else when (val known = s.usbKind(id)) {
                                null -> (UsbStreams.probeElm(port) ?: 0).also { s.setUsbKind(id, it) }
                                // a cable known as a KKL on a known SSM2 car with «Бережное подключение»: no «ATI» at
                                // 38400 baud on its K-line (it reached the other units; see GentleConnect), unless its
                                // session heard no echo at all (elmAskAgain)
                                0 -> if (GentleConnect.on(s.gentleConnect, s.lastRomId) && elmAskAgain != id) 0
                                    else { elmAskAgain = null; UsbStreams.probeElm(port, quick = true)?.also { s.setUsbKind(id, it) } ?: 0 }
                                else -> known
                            }
                        }
                        if (baud > 0) {
                            Repo.adapterFound.value = "USB $id → ELM327 ($baud бод)"
                            port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                            streams = UsbStreams(port)
                            // remembered as an ELM but silent now: another cable on the same chip, ask again next time
                            if (!elmSession(Elm327(streams.input, streams.output, streams), "USB", "usb $id") && kind == "auto") s.setUsbKind(id, 0)
                        } else if (kind == "elm_usb") {
                            Repo.link.value = LinkState.ERROR
                            Repo.linkMessage.value = "На USB не ELM327 (не отвечает на AT-команды). Это KKL-кабель? Выберите «Авто» или «KKL»"
                            delay(3000)
                        } else {
                            Repo.adapterFound.value = "USB $id → KKL"
                            // a pre-1999 car found on this cable before: straight to SSM1; if it stays silent (another
                            // car, or the ignition off for long), one ordinary SSM2 session, whose probe finds it again
                            // (not on a line that is another device's: SSM1 asks the unit itself, the SSM2 session listens)
                            if (s.ssm1Rom.isNotEmpty() && !ssm1Skip && !s.lineShared) {
                                if (!ssm1Session(port)) ssm1Skip = true
                            } else {
                                ssm1Skip = false
                                session(klineOnly = true, obd = { kklObd(port) }) { _ -> KklTransport(port, fixedLines = s.kklLevels >= 0).also { it.open(if (s.kklLevels >= 0) s.kklLevels else s.kklLines(id) ?: 0) } }
                            }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // the polling stopped on purpose (exit, the adapter released, settings changed): no error
                SsmTrace.log("polling stopped")
                throw e
            } catch (e: Exception) {
                SsmTrace.log("error: $e")
                // the wideband took this device (its connection was closed under us): not a cable fault
                if (SensorBoxLink.ecuLease?.permitted != false) {
                    Repo.link.value = LinkState.ERROR
                    Repo.linkMessage.value = kg.forester.sg.data.Failure.link(e, "Ошибка связи")
                    takenPauseMs = usbTaken.failed(e.toString(), android.os.SystemClock.elapsedRealtime(),
                        runCatching { driver.device.deviceName in usb.deviceList.keys }.getOrDefault(false))
                }
                if (takenPauseMs > 0) {
                    // neither the cable's fault nor the stream's: no blame, no reset
                    writeTimeoutStreak = 0
                    Repo.linkMessage.value = "Кабель забирает другое приложение. Закройте его, CarPulse подключится сам"
                    SsmTrace.log("USB: another app takes the cable, next try in ${takenPauseMs / 1000} s")
                } else if (!portOpen) {
                    // the chip did not even open (Roman's FT232R: «Reset failed: result=-1» every pass, see
                    // [UsbOpenFailures]). Not a session's error: the write-timeout streak and the stream blame stay as
                    // they are. A device taken by the wideband under us is not counted either
                    if (SensorBoxLink.ecuLease?.permitted != false) {
                        openStep = openFailures.failed(driver.device.deviceName, android.os.SystemClock.elapsedRealtime())
                        if (openFailures.streak >= UsbOpenFailures.BUS_RESET_FROM) Repo.linkMessage.value =
                            "Кабель не отвечает по USB. Сбрасываю USB-порт; не поможет — перевоткните кабель или попробуйте другой порт USB"
                    }
                } else if (e is com.hoho.android.usbserial.driver.SerialTimeoutException) {
                    // Some head units' OTG controller wedges after ACC off/on: writeRaw times out on the same port
                    // for minutes (see [writeTimeoutStreak]). Count only the hoho usb-serial SerialTimeoutException,
                    // not Bluetooth/Wi-Fi socket drops.
                    writeTimeoutStreak++
                    val name = driver.device.deviceName
                    // a device that has never got an ECU init through it in this run, with another one plugged in that
                    // this adapter setting would take: that one goes first next time (see UsbPick). A cable that has
                    // worked (Evgen's after ACC off/on) keeps its turn; the resets below go on either way
                    if (writeTimeoutStreak >= WRITE_TIMEOUT_STREAK &&
                        "%04X:%04X".format(driver.device.vendorId, driver.device.productId) !in ecuDevices && usbPick.wedge(name, pickedFrom))
                        SsmTrace.log("USB write timeouts × $writeTimeoutStreak on %04X:%04X $name: the other serial device first"
                            .format(driver.device.vendorId, driver.device.productId), keep = true)
                    if (writeTimeoutStreak >= WRITE_TIMEOUT_STREAK) {
                        resetUsbBeforeClose = true
                        Repo.linkMessage.value = "Магнитола не отправляет запросы в кабель. Возможно, магнитола " +
                            "перезагрузилась с зажиганием. Попробуйте другой порт USB или перевоткните кабель"
                    }
                } else {
                    writeTimeoutStreak = 0
                    // The USB device went away right after our stream start, before its first frame (Alexey's Xiaomi:
                    // «USB get_status request failed» 1.5 s after the 110-byte A8 01 request, then the device gone).
                    // Only that window counts: a cable pulled or a head unit asleep later in the run is not the stream's.
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val sinceStream = nowMs - streamInitAtMs
                    if (e is java.io.IOException && streamInitAtMs > 0L && sinceStream < STREAM_INIT_BLAME_MS) {
                        activeRomId?.let { rom ->
                            if (!streamBlame.strike(rom, nowMs)) SsmTrace.log("USB lost $sinceStream ms after the stream start, once for ROM $rom: not blamed yet (cranking does this)")
                            else if (usbGuiltyRoms.add(rom)) SsmTrace.log("USB lost $sinceStream ms after the stream start, fast poll off for ROM $rom in this run")
                        }
                    } else if (e is java.io.IOException && earlyUsbLoss(ecuInitAtMs, nowMs)) {
                        // Alexey's FT232RL cable on beta11 (2026-11-18): ECU init and VIN fine, then the device gone from
                        // USB 2-3 s later on an ordinary 122-byte read, every reconnect; his CH340 cable on the same phone
                        // and OTG reads the same ECU fine. Long frames are what the cable fails on: short requests and no
                        // stream for this ROM in this run.
                        activeRomId?.let { rom ->
                            // one loss is what the starter does a few seconds after the ECU init (see [UsbBlame])
                            if (!earlyBlame.strike(rom, nowMs)) {
                                SsmTrace.log("USB lost ${nowMs - ecuInitAtMs} ms after the ECU init, once for ROM $rom: not blamed yet (cranking does this)")
                                return@let
                            }
                            usbGuiltyRoms.add(rom)
                            if (ecuReadLimits[rom] != kg.forester.sg.ssm.SsmClient.MIN_SPLIT) {
                                ecuReadLimits[rom] = kg.forester.sg.ssm.SsmClient.MIN_SPLIT
                                SsmTrace.log("USB lost ${nowMs - ecuInitAtMs} ms after the ECU init: short requests " +
                                    "(${kg.forester.sg.ssm.SsmClient.MIN_SPLIT} addresses) and no fast poll for ROM $rom in this run")
                            }
                        }
                    }
                }
            } finally {
                runCatching { EcuLink.client?.close() }
                EcuLink.client = null
                runCatching { streams?.close() }
                // before the port is closed: usb-serial's close() closes the connection as well, and on a closed one the
                // reset quietly does nothing (controlTransfer gives -1, resetDevice false)
                if (resetUsbBeforeClose && !isUnitChip(driver)) runCatching { resetUsb(conn, port, driver.device.vendorId == 0x0403) }
                    .onFailure { SsmTrace.log("USB reset: $it") }
                if (usbNoted) kg.forester.sg.RunTrail.note("usb: closing")
                runCatching { if (op2 != null) op2.close() else port.close() }
                // the port's one reader (see PortReader) wakes from the request the close cancelled: wait for it to
                // leave, so the next pass never has a reader of this one still parked next to its own
                if (!kg.forester.sg.ssm.PortReader.release(port)) SsmTrace.log("USB: the port's reader still runs 500 ms after the close")
                runCatching { conn.close() }
                // still under the ECU's lease, so no other loop opens the device meanwhile
                if (openStep == UsbOpenFailures.Step.BUS_RESET) runCatching { busResetFresh(usb, driver.device) }
                    .onFailure { SsmTrace.log("USB reset: $it") }
                openDevice = null
                SensorBoxLink.releaseEcu()
                closeLogs()
            }
            val step = openStep
            if (takenPauseMs > 0) waitUsbChange(usb, takenPauseMs)
            else if (step != null) waitUsbChange(usb, openFailures.pauseMs(step))
            else delay(if (resetUsbBeforeClose) 2500 else 1000)
        }
    }

    /**
     * After a failed open (see [UsbOpenFailures]): usb-serial's open() has closed the connection it was given, and a reset
     * on a closed one does nothing (see [resetUsb]), so the bus reset goes through a connection of its own.
     */
    private fun busResetFresh(usb: UsbManager, device: android.hardware.usb.UsbDevice) {
        val c = usb.openDevice(device)
        if (c == null) { SsmTrace.log("USB open failures × ${openFailures.streak}: no connection for the reset"); return }
        try {
            SsmTrace.log("USB open failures × ${openFailures.streak}: resetDevice returned ${resetDevice(c)}")
        } finally { runCatching { c.close() } }
    }

    /**
     * The pause after a failed open, cut short when the USB device list changes: a re-plugged cable or one back from the
     * bus reset is tried at once rather than at the end of a long back-off.
     */
    private suspend fun waitUsbChange(usb: UsbManager, ms: Long) {
        val before = runCatching { usb.deviceList.keys.toSet() }.getOrNull()
        val until = android.os.SystemClock.elapsedRealtime() + ms
        while (android.os.SystemClock.elapsedRealtime() < until) {
            delay(500)
            if (before != null && runCatching { usb.deviceList.keys.toSet() }.getOrNull().let { it != null && it != before }) return
        }
    }

    /** `UsbDeviceConnection.resetDevice()`, a bus reset: in AOSP but @UnsupportedAppUsage, not in the SDK, so by reflection. */
    private fun resetDevice(conn: android.hardware.usb.UsbDeviceConnection): Boolean? =
        runCatching { conn.javaClass.getMethod("resetDevice").invoke(conn) as? Boolean }
            .onFailure { SsmTrace.log("USB resetDevice: $it") }.getOrNull()

    /**
     * See [writeTimeoutStreak]. Runs on the still open [conn] (see [usbResetPlan]). The soft FTDI reset and the cleared
     * endpoint halt leave the streak as it is, so a chip that keeps timing out after them still reaches the hard reset;
     * the hard reset clears it.
     */
    private fun resetUsb(conn: android.hardware.usb.UsbDeviceConnection, port: UsbSerialPort, ftdi: Boolean) {
        val streak = writeTimeoutStreak
        for (step in usbResetPlan(streak, ftdi)) when (step) {
            UsbResetStep.FTDI_SOFT -> {
                val rc = intArrayOf(FTDI_RESET_PURGE_RX, FTDI_RESET_PURGE_TX, FTDI_RESET_SIO)
                    .map { conn.controlTransfer(FTDI_VENDOR_OUT, FTDI_SIO_RESET, it, 0, null, 0, 1000) }
                SsmTrace.log("USB write timeouts × $streak: FTDI soft reset, rc ${rc.joinToString(" ")}")
                // a chip that refuses even control requests is stuck harder: on to the next step
                if (rc.all { it >= 0 }) return
            }
            UsbResetStep.CLEAR_HALT -> {
                // the standard CLEAR_FEATURE(ENDPOINT_HALT) on the bulk endpoints, out and in: every chip takes it (a
                // CH340 or a PL2303 has no soft reset of its own), the device keeps its address, no permission dialog.
                // The host's data toggle stays as it was: at most a packet lost, and the port is opened anew right after
                val eps = listOfNotNull(runCatching { port.writeEndpoint }.getOrNull(), runCatching { port.readEndpoint }.getOrNull())
                val rc = eps.map { conn.controlTransfer(USB_RECIP_ENDPOINT_OUT, USB_CLEAR_FEATURE, USB_ENDPOINT_HALT, it.address, null, 0, 1000) }
                SsmTrace.log("USB write timeouts × $streak: endpoint halt cleared, rc ${rc.joinToString(" ").ifEmpty { "(no endpoints)" }}")
                if (rc.isNotEmpty() && rc.all { it >= 0 }) return
            }
            UsbResetStep.BUS -> {
                // a bus reset: some kernels give the device a new address, and Android asks for the permission again
                val ok = resetDevice(conn)
                SsmTrace.log("USB write timeouts × $streak: resetDevice returned $ok")
                if (ok == true) writeTimeoutStreak = 0
                return
            }
        }
    }

    /**
     * USB devices the driver table does not list but whose chip vendor we know (FTDI, WCH CH340, Prolific,
     * Silicon Labs): KKL clones and rebadged cables (e.g. an OpenPort 1.3 with its own product id) come with ids
     * nobody listed.
     */
    private fun unknownSerial(usb: UsbManager, known: List<UsbSerialDriver>): List<UsbSerialDriver> {
        val names = known.map { it.device.deviceName }.toSet()
        return usb.deviceList.values.filter { it.deviceName !in names }.mapNotNull { d ->
            runCatching<UsbSerialDriver?> {
                when (d.vendorId) {
                    0x0403 -> FtdiSerialDriver(d)
                    0x1A86 -> com.hoho.android.usbserial.driver.Ch34xSerialDriver(d)
                    0x067B -> com.hoho.android.usbserial.driver.ProlificSerialDriver(d)
                    0x10C4 -> com.hoho.android.usbserial.driver.Cp21xxSerialDriver(d)
                    // not a generic CDC-ACM fallback: a head unit's internal 4G modem looks like one; a CANable by its name only
                    else -> if (kg.forester.sg.ssm.Slcan.matches(d.vendorId, d.productId, runCatching { d.productName }.getOrNull())) CdcAcmSerialDriver(d) else null
                }
            }.getOrNull()?.takeIf { it.ports.isNotEmpty() }
        }
    }

    private fun isOp2(d: UsbSerialDriver) = OpenPort2.matches(d.device.vendorId, d.device.productId)
    /**
     * By its ids, or by its name: an FTDI chip whose product id got wiped to 0000 (seen on an OpenPort 1.3,
     * typical of the FTDI driver "bricking" clone chips) still says "Tactrix OpenPort 1.3" and wants its RTS cleared.
     */
    private fun isOp13(d: UsbSerialDriver) = OpenPort13.matches(d.device.vendorId, d.device.productId) ||
        (d.device.vendorId == OpenPort13.VID && runCatching { d.device.productName }.getOrNull()?.contains("OpenPort 1.3", true) == true)

    /**
     * One plain round: [raw] the bytes of the whole list, [asked] what was asked for in this round with its bytes [got],
     * [ages] how old the others are (null: all of it was asked for).
     */
    private class PlainRound(val raw: ByteArray, val asked: IntArray, val got: ByteArray, val ages: kg.forester.sg.ssm.ReadAges?)

    /**
     * One plain read of [read]: with [slow] only what that round asks, the rest as it last read (see [SlowPoll]). A round
     * lost (the ECU mute, Bluetooth dropped a moment) leaves the values their age, and what gets too old is asked at once.
     */
    private suspend fun readPlain(client: SsmClient, read: IntArray, slow: SlowPoll?): PlainRound? {
        if (slow == null) return EcuLink.mutex.withLock { client.read(read) }?.let { PlainRound(it, read, it, null) }
        val ask = slow.plan(read, kg.forester.sg.data.Mono.ms(), standing = (Repo.live.value.rpm ?: 0) < TURNING_RPM)
        val got = EcuLink.mutex.withLock { client.read(ask) } ?: return null
        val now = kg.forester.sg.data.Mono.ms()
        val whole = slow.fill(read, ask, got, now)
        // only the plain cables' turns: a K-line's come round in a second or two
        kg.forester.sg.data.RrAge.turnMs = if (ask.size < read.size) slow.turnMs(read).coerceAtMost(TURN_TOP_MS) else 0L
        return PlainRound(whole, ask, got, if (ask.size < read.size) slow.ages(read, now) else null)
    }

    /** A head unit's own serial chip (see [UsbPick.isUnitChip]): never taken for a cable, never reset. */
    private fun isUnitChip(d: UsbSerialDriver) = SensorBoxLink.isUnitChip(d)

    /** A USB-CAN stick speaking slcan (CANable): the dash CAN of a sports ECU, not a diagnostic cable. */
    private fun isCanable(d: UsbSerialDriver) = kg.forester.sg.ssm.Slcan.matches(
        d.device.vendorId, d.device.productId, runCatching { d.device.productName }.getOrNull())

    /** [d] is one [pickDriver] may take for [kind]. */
    private fun takes(kind: String, d: UsbSerialDriver): Boolean = when (kind) {
        "op2" -> isOp2(d) || isOp13(d)
        "canable" -> isCanable(d) || (!isOp2(d) && !isOp13(d) && CanLinks.mayProbe(d.device.deviceName))
        "auto" -> true
        else -> !isOp2(d) && !isCanable(d)
    }

    private fun pickDriver(kind: String, drivers: List<UsbSerialDriver>): UsbSerialDriver? = when (kind) {
        // "OpenPort" picked for an OpenPort 1.3: it is a K-line cable like a KKL, just use it as one
        "op2" -> drivers.firstOrNull { isOp2(it) } ?: drivers.firstOrNull { isOp13(it) }
        // the CANable by its ids, else a USB serial chip to ask what CAN protocol it speaks (see CanLinks)
        "canable" -> drivers.firstOrNull { isCanable(it) }
            ?: drivers.firstOrNull { !isOp2(it) && !isOp13(it) && CanLinks.mayProbe(it.device.deviceName) }
        "auto" -> drivers.firstOrNull { isOp2(it) } ?: drivers.firstOrNull { isOp13(it) } ?: drivers.firstOrNull { isCanable(it) } ?: drivers.firstOrNull()
        else -> drivers.firstOrNull { !isOp2(it) && !isCanable(it) }
    }

    private val usbTrail = kg.forester.sg.TrailThrottle(60_000L)

    private var lastUsbList = ""
    private var lastKept = ""

    /** Every USB device, recognised or not, once per change: shows in a sent log which cable someone has. */
    private fun logUsbDevices(usb: UsbManager, drivers: List<UsbSerialDriver>) {
        val known = drivers.map { it.device.deviceName }.toSet()
        val list = usb.deviceList.values.joinToString("; ") { d ->
            "%04X:%04X %s %s%s".format(
                d.vendorId, d.productId, d.manufacturerName ?: "", d.productName ?: "",
                if (d.deviceName in known) " [serial]" else "",
            ).trim()
        }
        if (list != lastUsbList) {
            lastUsbList = list
            SsmTrace.log("USB: ${list.ifEmpty { "нет устройств" }}")
        }
    }

    /** Demo data instead of a cable; trips, fuel and logs are left alone. */
    private suspend fun demoLoop() {
        // nothing learned from the car carries into the demo, nothing from the demo into the car (see the end)
        guard.reset()
        Repo.checkEngine.value = null // no check-engine lamp in the demo: its codes are only on «Ошибки» (DtcDemo)
        kg.forester.sg.ui.DtcDemo.reset()
        Repo.link.value = LinkState.CONNECTED
        Repo.linkMessage.value = "Демо-данные (без машины)"
        knock.reset(System.currentTimeMillis(), record = false)
        // a trip counted in memory only (never saved), so the fuel screen shows something in the demo
        val demoStart = System.currentTimeMillis()
        Demo.startMs = demoStart
        var demoTrip = kg.forester.sg.data.Trip(startMs = demoStart, endMs = demoStart, distanceKm = 0.0, fuelL = 0.0)
        var lastDemo = demoStart
        // the gas system (ГБО) switched as on a drive, its gas counted in memory only like the trip above
        val demoLpg = LpgDemo()
        val demoDyno = DynoPoll()
        while (scope.isActive && Repo.settings.demo) {
            val now = System.currentTimeMillis()
            val (snap, tcu) = Demo.ecu(now)
            Repo.live.value = snap
            freshSample()
            addHistory(snap)
            knock.process(snap, record = false)
            extras(snap, now)
            // a pull on the dyno's screen as fast as the cable's short list gives it
            val dynoFast = demoDyno.wanted(Repo.dynoTab.value, snap, now)
            if (Repo.settings.gearbox != "mt") {
                Repo.tcu.value = lockUp(tcu, snap, now)
                Repo.tcuStatus.value = "АКПП: демо"
                if (!dynoFast) {
                    Repo.tcuHistory.add(tcu)
                }
            }
            val bearing = if ((snap.speedKmh ?: 0) > 3) Demo.bearing(now) else null
            val (lat, lon) = Demo.position(now, (snap.speedKmh ?: 0).toFloat(), bearing)
            Repo.gps.value = GpsFix(
                speedKmh = (snap.speedKmh ?: 0).toFloat(), altitudeM = 195.0, accuracyM = 5f, satellites = 9,
                timeMs = now, bearing = bearing, lat = lat, lon = lon,
                arrivedMs = android.os.SystemClock.elapsedRealtime(),
            )
            val lh = Demo.litersPerHour(snap)
            val v = snap.speedKmh ?: 0
            val tank = Repo.settings.tankL.takeIf { it > 0 } ?: 60.0
            val dtH = (now - lastDemo) / 3_600_000.0
            lastDemo = now
            val km = v * dtH; val l = lh * dtH
            val lpgCfg = LpgCfg.of(Repo.settings)
            val gas = demoLpg.step(now, snap, l, lpgCfg)
            demoTrip = demoTrip.copy(
                endMs = now, distanceKm = demoTrip.distanceKm + km, fuelL = demoTrip.fuelL + l,
                cityKm = demoTrip.cityKm + if (v in 3..59) km else 0.0, cityL = demoTrip.cityL + if (v in 3..59) l else 0.0,
                hwyKm = demoTrip.hwyKm + if (v >= 60) km else 0.0, hwyL = demoTrip.hwyL + if (v >= 60) l else 0.0,
                idleS = demoTrip.idleS + if (v < 3) dtH * 3600 else 0.0, idleL = demoTrip.idleL + if (v < 3) l else 0.0,
                maxRpm = maxOf(demoTrip.maxRpm, snap.rpm ?: 0),
                gasL = demoTrip.gasL + gas.gasL, gasKm = demoTrip.gasKm + if (demoLpg.mode == FuelMode.GAS) km else 0.0, gasEqL = demoTrip.gasEqL + gas.gasEqL,
            )
            val left = tank * 0.62
            // the demo's own car: a usual figure until its trip has the km for an average
            val petrolPer100 = FuelCalc.rangePer100(demoTrip, emptyList()) ?: 10.0
            Repo.trip.value = Repo.trip.value.copy(
                trip = demoTrip, instLh = lh, instKnown = true, instPer100 = if (v >= 5) lh / v * 100 else null, fuelLeftL = left, fuelShare = (left / tank).toFloat(),
                // as with the car: the trip's first minutes (a jam, a hard pull) must not swing the range
                rangeKm = FuelCalc.rangeStep(left / petrolPer100 * 100),
                lpg = demoLpg.now(now, lpgCfg, lh, v.toDouble(), demoTrip, petrolPer100),
            )
            delay(if (dynoFast) 33 else 250)
        }
        // demo off: none of its made-up numbers may stay on the screen as if they were the car's
        Repo.live.value = EcuSnapshot()
        Repo.tcu.value = null
        Repo.history.clear()
        Repo.tcuHistory.clear()
        Repo.sampleAge.lost()
        Repo.stale.value = false
        Repo.gps.value = null
        Repo.trip.value = kg.forester.sg.data.TripState()
        Repo.guard.value = GuardState()
        Repo.shift.value = kg.forester.sg.data.ShiftNow()
        guard.reset()
        RulesHost.restore(this) // this car's own idle samples, not the demo's
        Repo.link.value = LinkState.NO_CABLE
    }

    /**
     * A Bluetooth adapter over the serial port profile: an ELM327 (and clones), or a Multitronics trip computer
     * ([multitronics], or tried when the device does not answer as an ELM327). Returns false if it did not connect.
     */
    @SuppressLint("MissingPermission")
    private suspend fun bluetoothSession(addr: String, label: String, quiet: Boolean = false, multitronics: Boolean = false): Boolean {
        val name = label.ifEmpty { addr }
        if (multitronics) {
            val (kind, sock) = btSocket(addr, label, quiet) ?: return false
            if (multitronicsSession(sock, name)) btWorked(addr, kind) else {
                Repo.link.value = LinkState.ERROR
                Repo.linkMessage.value = "$name не отвечает как Multitronics"
            }
            return true
        }
        val dev = btDevice(addr, label, quiet) ?: return false
        // an adapter that drops the link right after it came up (Broken pipe on the first command) may hold another kind
        // of socket: each kind gets its turn
        val dropped = ArrayList<BtSocketKind>()
        // "auto" with nobody answering: not a third page of an adapter that is not there, unless it is the kind that worked
        var kinds = btPlan.order(addr).let { o -> if (quiet && o.first() != BtSocketKind.CHANNEL1) o - BtSocketKind.CHANNEL1 else o }
        while (kinds.isNotEmpty()) {
            val (kind, sock) = btConnect(dev, kinds) ?: break
            Repo.adapterFound.value = "Bluetooth $name → ELM327"
            try { delay(BtLinkPlan.SETTLE_MS) } catch (e: kotlinx.coroutines.CancellationException) { runCatching { sock.close() }; throw e }
            var failure = ElmOpenFailure.NOT_ELM
            if (elmSession(Elm327(sock.inputStream, sock.outputStream, sock), "Bluetooth", "bt $addr", opened = { btWorked(addr, kind) }) { failure = BtLinkPlan.classify(it) }) return true
            currentCoroutineContext().ensureActive()
            if (failure == ElmOpenFailure.NOT_ELM) {
                // a live link, not an ELM327: perhaps a Multitronics box (on a new connection: the ELM's reset went to it as noise)
                SsmTrace.log("$name: not an ELM327, trying Multitronics")
                Repo.link.value = LinkState.ERROR
                Repo.linkMessage.value = "Адаптер не отвечает как ELM327"
                if (dropped.isEmpty() && btDropNote?.first == addr) btDropNote = null
                val (k, again) = btConnect(dev, BtLinkPlan.order(kind)) ?: return true
                if (multitronicsSession(again, name)) { btWorked(addr, k); return true }
                if (dropped.isEmpty()) return true
                break // the other kinds dropped the link, and this one reached something that is no adapter
            }
            if (btYield) return false
            dropped += kind
            kinds = BtLinkPlan.after(btPlan.order(addr), kind)
            SsmTrace.log("bt link (${kind.title}) dropped right after connecting" + (kinds.firstOrNull()?.let { ", next: ${it.title}" } ?: ""))
            if (kinds.isNotEmpty()) delay(BtLinkPlan.RETRY_PAUSE_MS)
        }
        Repo.adapterFound.value = ""
        if (dropped.isEmpty()) {
            if (btDropNote?.first == addr) btDropNote = null
            if (!quiet) {
                Repo.link.value = LinkState.NO_CABLE
                Repo.linkMessage.value = "Адаптер $name не отвечает (включено зажигание?)"
            }
            return false
        }
        SsmTrace.log("$name: the adapter drops the link right after connecting (${dropped.joinToString { it.title }}), no kind of socket holds: busy with another app or the head unit?")
        val note = "Адаптер $name обрывает связь сразу после подключения: возможно, он занят другим приложением " +
            "(Torque, Car Scanner) или магнитолой. Закройте их или удалите адаптер из сопряжённых и подключите заново"
        btDropNote = addr to note
        Repo.link.value = LinkState.ERROR
        Repo.linkMessage.value = note
        return false
    }

    /** Which kind of Bluetooth socket to try first for each adapter (see [BtLinkPlan]). */
    private val btPlan by lazy { BtLinkPlan().also { it.load(Repo.settings.btSocketKinds) } }

    /** The socket whose connect() is running now: closing it from another thread ends the wait (see [releaseAdapter]). */
    @Volatile private var btConnecting: android.bluetooth.BluetoothSocket? = null

    /** The adapter (its address) that dropped the link on every kind of socket, and what the screen says of it until a try ends otherwise. */
    @Volatile private var btDropNote: Pair<String, String>? = null

    /** The adapter at [addr] answered on this [kind] of socket: the first to try next time. */
    private fun btWorked(addr: String, kind: BtSocketKind) {
        btDropNote = null
        if (btPlan.worked(addr, kind)) Repo.settings.btSocketKinds = btPlan.encode()
    }

    /** A serial port profile connection to the paired device [addr]; null (with the reason on screen) if none. */
    private suspend fun btSocket(addr: String, label: String, quiet: Boolean): Pair<BtSocketKind, android.bluetooth.BluetoothSocket>? {
        val dev = btDevice(addr, label, quiet) ?: return null
        btConnect(dev, btPlan.order(addr))?.let { return it }
        if (!quiet) {
            Repo.link.value = LinkState.NO_CABLE
            Repo.linkMessage.value = "Адаптер ${label.ifEmpty { addr }} не отвечает (включено зажигание?)"
        }
        return null
    }

    /** The paired device [addr], ready to connect to; null (with the reason on screen) if Bluetooth is not. */
    @SuppressLint("MissingPermission")
    private fun btDevice(addr: String, label: String, quiet: Boolean): android.bluetooth.BluetoothDevice? {
        if (addr.isEmpty()) {
            Repo.link.value = LinkState.NO_CABLE
            Repo.linkMessage.value = "Выберите Bluetooth-адаптер: Настройки → «Машина и адаптер»"
            return null
        }
        if (!btAllowed()) {
            Repo.link.value = LinkState.NO_PERMISSION
            Repo.linkMessage.value = "Нет разрешения на Bluetooth (Настройки → «Машина и адаптер»)"
            return null
        }
        val bt = (getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        if (bt == null || !bt.isEnabled) {
            if (!quiet) {
                Repo.link.value = LinkState.NO_CABLE
                Repo.linkMessage.value = "Bluetooth выключен"
            }
            return null
        }
        val name = label.ifEmpty { addr }
        if (!quiet) Repo.link.value = LinkState.CONNECTING
        // the advice for an adapter that drops the link stays up through the next try: 3 s between tries is no time to read it
        Repo.linkMessage.value = btDropNote?.takeIf { it.first == addr }?.second ?: "Подключение к $name…"
        SsmTrace.log("=== Bluetooth $name $addr, шина ${Repo.settings.bus}")
        return bt.getRemoteDevice(addr).also { runCatching { bt.cancelDiscovery() } }
    }

    /** The first of [kinds] of socket to connect to [dev], each try told in the journal with its time; null if none did. */
    @SuppressLint("MissingPermission", "DiscouragedPrivateApi")
    private suspend fun btConnect(dev: android.bluetooth.BluetoothDevice, kinds: List<BtSocketKind>): Pair<BtSocketKind, android.bluetooth.BluetoothSocket>? {
        val spp = java.util.UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val ctx = currentCoroutineContext()
        for (kind in kinds) {
            if (btYield) return null
            val from = android.os.SystemClock.elapsedRealtime()
            var sock: android.bluetooth.BluetoothSocket? = null
            val error = runCatching {
                val made = when (kind) {
                    BtSocketKind.SECURE -> dev.createRfcommSocketToServiceRecord(spp)
                    BtSocketKind.INSECURE -> dev.createInsecureRfcommSocketToServiceRecord(spp)
                    BtSocketKind.CHANNEL1 -> dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        .invoke(dev, 1) as android.bluetooth.BluetoothSocket
                }
                sock = made
                btConnecting = made
                if (btYield) throw java.io.IOException("a USB cable is there")
                ctx.ensureActive() // cancelled before the socket was there for releaseAdapter to close
                made.connect()
            }.exceptionOrNull()?.let { if (it is java.lang.reflect.InvocationTargetException) it.cause ?: it else it }
            btConnecting = null
            val ms = android.os.SystemClock.elapsedRealtime() - from
            if (error != null || !ctx.isActive) runCatching { sock?.close() }
            ctx.ensureActive()
            SsmTrace.log("bt connect ${kind.title}: " + if (error == null) "ok in $ms ms" else "$error after $ms ms")
            if (error == null) return kind to sock!!
        }
        return null
    }

    /**
     * A Multitronics trip computer (MPC-800) on Bluetooth: it reads the car itself, we ask it for what it read, about
     * five times a second. False if it did not answer as one (the socket is closed either way).
     */
    private suspend fun multitronicsSession(sock: android.bluetooth.BluetoothSocket, name: String): Boolean {
        val box = kg.forester.sg.ssm.MultitronicsBox(sock.inputStream, sock.outputStream)
        val mt = kg.forester.sg.ssm.Multitronics
        try {
            Repo.link.value = LinkState.CONNECTING
            Repo.linkMessage.value = "Подключение к $name (Multitronics)…"
            // its app asks once a second; a box still busy with the noise of an ELM's reset gets a few tries
            val info = (0 until 4).firstNotNullOfOrNull { runCatching { box.request(mt.IDENTIFY, 1200) }.getOrNull()?.let { mt.info(it) } }
                ?: return false
            SsmTrace.log("Multitronics: ${info.model}, «${info.version}», build ${info.build}")
            // the build its app 02.10.2026 is made for: another may lay the values out otherwise
            if (info.build != 83) SsmTrace.log("Multitronics: build ${info.build}, the values are read as for 83")
            runCatching { box.request(mt.clock(), 600) }
            Repo.adapterFound.value = "Bluetooth $name → Multitronics ${info.model}"
            ecuWatch.clear(); tcuWatch.clear(); handBits.clear()
            Repo.obdMode.value = false
            Repo.ecuInit.value = null; Repo.ecuInitRaw.value = null
            Repo.tcuStatus.value = "АКПП: нет (данные Multitronics)"
            mt.active = true
            val seen = HashSet<String>()
            var failures = 0
            val silence = kg.forester.sg.ssm.ObdSilence()
            while (scope.isActive && failures < 5 && !Repo.settings.demo && !kg.forester.sg.ecuflash.EcuFlash.busy && Repo.settings.adapter.let { it == "mt_bt" || it == "auto" || it == "elm_bt" }) {
                val now = System.currentTimeMillis()
                // the pause by the clock that never leaps: with the unit's set back an hour it would last an hour
                val began = kg.forester.sg.data.Mono.ms()
                val f = box.request(mt.STATUS, 1000)?.takeIf { mt.isStatus(it) }
                if (f == null) {
                    failures++
                    if (silence.silent(kg.forester.sg.data.Mono.ms())) {
                        SsmTrace.log("Multitronics: silent, values cleared")
                        clearLive()
                        Repo.link.value = LinkState.NO_ECU
                        Repo.linkMessage.value = "Multitronics не отвечает"
                    }
                    tracker.tick(now)
                    continue
                }
                failures = 0
                silence.good(kg.forester.sg.data.Mono.ms())
                val v = mt.values(f, seen)
                mt.publish(v)
                Repo.link.value = LinkState.CONNECTED
                Repo.linkMessage.value = "Multitronics ${info.model} · ${info.version}" + mt.protocol(f).takeIf { it > 0 }?.let { " · протокол $it" }.orEmpty()
                val params = mt.params(v)
                if (Repo.rrAvailable.value != params) Repo.rrAvailable.value = params
                Repo.rrPolled.value = params
                Repo.rrValues.value = mt.extras(v)
                Repo.pollAddresses.value = v.size
                onSnapshot(mt.snapshot(v, now, Repo.settings.tankL), now)
                delay((200 - (kg.forester.sg.data.Mono.ms() - began)).coerceAtLeast(0))
            }
            Repo.link.value = LinkState.NO_ECU
            Repo.linkMessage.value = "Multitronics не отвечает"
            return true
        } catch (e: Exception) {
            SsmTrace.log("Multitronics: $e")
            Repo.link.value = LinkState.ERROR
            Repo.linkMessage.value = "Связь с Multitronics потеряна"
            return true
        } finally {
            mt.reset()
            Repo.rrAvailable.value = emptyList(); Repo.rrPolled.value = emptyList(); Repo.rrValues.value = emptyMap()
            closeLogs()
            runCatching { sock.close() }
        }
    }

    private fun btAllowed() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /**
     * "Auto" without anything on USB: the chosen Bluetooth adapter, or else any paired device named like an
     * OBD adapter (the one that answers is remembered).
     */
    @SuppressLint("MissingPermission")
    private suspend fun autoBluetooth(): Boolean {
        if (!btAllowed()) { btDropNote = null; return false }
        val bt = (getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        if (bt == null || !bt.isEnabled) { btDropNote = null; return false }
        // each try pages the adapter, and the radio is shared with what plays music or runs wireless CarPlay
        val now = android.os.SystemClock.elapsedRealtime()
        val pause = Repo.autoBtPause
        if (!pause.due(now)) return false
        val s = Repo.settings
        val usb = getSystemService(Context.USB_SERVICE) as UsbManager
        btYield = false
        // a cable the unit enumerates while a connect() waits for an adapter that is not there (up to 18 s for each kind
        // of socket) had to wait for all of it, about 40 s after the start: the try is dropped as soon as there is one
        val cableWatch = scope.launch {
            while (isActive) {
                delay(1000)
                if (runCatching { ecuCableThere(usb) }.getOrDefault(false)) {
                    btYield = true
                    btConnecting?.let { SsmTrace.log("a USB cable is there: the Bluetooth try is dropped"); runCatching { it.close() } }
                    break
                }
            }
        }
        val connected = try { autoBluetoothTry(bt, s) } finally { cableWatch.cancel() }
        if (connected) pause.reset() else if (!btYield) pause.failed(android.os.SystemClock.elapsedRealtime())
        btYield = false
        return connected
    }

    /** A USB cable the "Auto" loop would take now (the same question it asks itself, see [pollLoop]). */
    private fun ecuCableThere(usb: UsbManager): Boolean {
        val known = adapterProber.findAllDrivers(usb)
        return pickDriver("auto", SensorBoxLink.forEcu(known + unknownSerial(usb, known)).filterNot(::isUnitChip)) != null
    }

    /** "Auto"'s Bluetooth try gives way to a USB cable: no further kind of socket, no further adapter. */
    @Volatile private var btYield = false

    @SuppressLint("MissingPermission")
    private suspend fun autoBluetoothTry(bt: android.bluetooth.BluetoothAdapter, s: kg.forester.sg.data.Settings): Boolean =
        if (s.btAddress.isNotEmpty()) bluetoothSession(s.btAddress, s.btName, quiet = true) else {
            val candidates = runCatching { bt.bondedDevices.toList() }.getOrDefault(emptyList())
                .filter { d -> OBD_NAMES.any { (d.name ?: "").uppercase().contains(it) } }
            candidates.any { d ->
                !btYield && bluetoothSession(d.address, d.name ?: "", quiet = true).also { ok ->
                    if (ok) { s.btAddress = d.address; s.btName = d.name ?: d.address }
                }
            }
        }

    /** The automatic Wi-Fi ELM327 try (see [wifiSession]): its pause after failures, and the network it was for. */
    private val wifiAutoPause = kg.forester.sg.data.RetryPause(10_000L, 300_000L)
    private var wifiAutoNet = ""
    /** A Wi-Fi ELM327 picked by hand: the failure last written to the journal, and when. */
    private var wifiFailTold = ""
    private var wifiFailToldMs = 0L

    /**
     * Wi-Fi ELM327: the head unit joins the adapter's own network, the adapter listens on TCP (192.168.0.10:35000
     * on nearly all of them). The socket is bound to that Wi-Fi, which has no internet and is otherwise skipped
     * by Android. With [explicit] false ("Auto") it is only tried when we are on the adapter's subnet.
     */
    private suspend fun wifiSession(explicit: Boolean): Boolean {
        val (host, port) = Repo.settings.wifiHost.split(':').let { it[0].trim() to (it.getOrNull(1)?.trim()?.toIntOrNull() ?: 35000) }
        // of two networks at once (a phone with a wireless Android Auto dongle) the one the adapter's address is in
        val pick = kg.forester.sg.data.WifiPick.of(this, host)
        val wifi = pick?.found
        if (wifi == null) {
            if (explicit) {
                Repo.link.value = LinkState.NO_CABLE
                Repo.linkMessage.value = "Нет Wi-Fi: подключитесь к сети адаптера (обычно WiFi_OBDII, V-LINK…)"
            }
            return false
        }
        if (!explicit) {
            if (!pick.same) return false
            val addrs = (getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).getLinkProperties(wifi)?.linkAddresses
            // a home network on the adapter's 192.168.0.x with no ELM327 in it (F87H4RUJ: 892 failed connects, one every
            // pass of the loop): tried again after a growing pause, at once on another network
            val net = "$wifi $addrs"
            if (net != wifiAutoNet) { wifiAutoNet = net; wifiAutoPause.reset() }
            if (!wifiAutoPause.due(android.os.SystemClock.elapsedRealtime())) return false
        }
        Repo.link.value = LinkState.CONNECTING
        Repo.linkMessage.value = "Подключение к Wi-Fi адаптеру $host:$port…"
        // a hand-picked adapter that keeps failing is tried every few seconds: its header once per series of failures
        if (!explicit || wifiFailTold.isEmpty()) SsmTrace.log("=== Wi-Fi $host:$port, шина ${Repo.settings.bus}")
        val sock = runCatching {
            wifi.socketFactory.createSocket().also {
                it.connect(java.net.InetSocketAddress(host, port), 2000)
                it.tcpNoDelay = true
            }
        }.getOrElse { e ->
            if (explicit) {
                // picked by hand: tried every few seconds, told when the reason changes or every 5 minutes
                val now = android.os.SystemClock.elapsedRealtime()
                val why = e.javaClass.simpleName
                if (why != wifiFailTold || now - wifiFailToldMs > 300_000) {
                    wifiFailTold = why; wifiFailToldMs = now
                    SsmTrace.log("wifi connect: $e${if (pick.same) "" else " (no network of the adapter's address: another Wi-Fi is on)"}")
                }
                Repo.link.value = LinkState.NO_CABLE
                Repo.linkMessage.value = if (pick.same) "Wi-Fi адаптер $host:$port не отвечает"
                    else "Включён другой Wi-Fi, не сеть адаптера (обычно WiFi_OBDII, V-LINK…). Беспроводной Android Auto тоже занимает Wi-Fi телефона"
            } else {
                val now = android.os.SystemClock.elapsedRealtime()
                wifiAutoPause.failed(now)
                SsmTrace.log("wifi connect: $e (no ELM327 on this network? next try in ${wifiAutoPause.waitMs(now) / 1000} s, at once on another network)")
            }
            return false
        }
        if (!explicit) wifiAutoPause.reset()
        wifiFailTold = ""
        Repo.adapterFound.value = "Wi-Fi $host:$port → ELM327"
        elmSession(Elm327(sock.getInputStream(), sock.getOutputStream(), sock), "Wi-Fi", "wifi $host")
        return true
    }

    /**
     * An ELM327 on any link: SSM on the K-line or CAN first, standard OBD-II when the car does not answer SSM. A car
     * known through this adapter ([key]) as no SSM one goes straight to the OBD-II of its last connection (see ObdLinkMemo).
     * Returns false if the adapter did not answer as an ELM327 at all; [failed] is then told why, instead of the message
     * on screen. [opened]: it did answer.
     */
    private suspend fun elmSession(elm: Elm327, via: String, key: String, opened: () -> Unit = {}, failed: ((Exception) -> Unit)? = null): Boolean {
        val note = kg.forester.sg.ssm.ObdLinkNote(key, { Repo.settings.obdLinks }, { Repo.settings.obdLinks = it })
        elmNote = note
        elmNow = elm
        fun obd(savedOnly: Boolean): ElmObd? = ElmObd(elm, note.memo.habits) { note.habits(it) }
            .takeIf { it.openSaved(fresh = savedOnly) || (!savedOnly && it.open()) }
        try {
            try {
                elm.open()
            } catch (e: Exception) {
                SsmTrace.log("ELM ($via) does not answer: $e (${elm.story()}${if (via == "Bluetooth") "; ${btState()}" else ""})")
                if (failed != null) { failed(e); return false }
                Repo.link.value = LinkState.ERROR
                Repo.linkMessage.value = "Адаптер не отвечает как ELM327"
                return false
            }
            SsmTrace.log("ELM ($via): ${elm.version}")
            opened()
            if (note.memo.obdFirst(otherKnown(), subaruKnown())) {
                Repo.linkMessage.value = "Подключаюсь по OBD-II, как в прошлый раз…"
                SsmTrace.log("OBD-II first, protocol ${note.memo.habits.protocol}: not an SSM car by its last connections")
                runCatching { obd(savedOnly = true) }.onFailure { SsmTrace.log("obd: $it") }.getOrNull()?.let { obdSession(it, first = true) }
            }
            session(obd = { obd(savedOnly = false) }) { kline ->
                if (kline) ElmKLineTransport(elm).also { it.open() } else ElmCanTransport(elm).also { it.open() }
            }
            return true
        } catch (e: kotlinx.coroutines.CancellationException) {
            SsmTrace.log("polling stopped")
            throw e
        } catch (e: Exception) {
            SsmTrace.log("error: $e")
            // what the link did before it went, and what else the radio had to do: the cause of the break, for the next journal
            SsmTrace.log("ELM ($via) link: ${elm.story()}${if (via == "Bluetooth") "; ${btState()}" else ""}", keep = elm.held)
            elmHeld = elm.held && e is java.io.IOException && e !is kg.forester.sg.ssm.ElmTimeout
            Repo.link.value = LinkState.ERROR
            Repo.linkMessage.value = kg.forester.sg.data.Failure.link(e, "Ошибка связи")
            return true
        } finally {
            elmNote = null
            elmNow = null
            EcuLink.client?.close()
            EcuLink.client = null
            elm.close()
            closeLogs()
        }
    }

    /** What is remembered of the ELM327 in use; null on any other link. */
    private var elmNote: kg.forester.sg.ssm.ObdLinkNote? = null

    /** The ELM327 in use, for what it turned out not to do ([NoAnswerText]); null on any other link. */
    @Volatile private var elmNow: Elm327? = null

    /** The last ELM327 link had carried answers for a while and broke: made again at once. */
    private var elmHeld = false

    /** The pause before an ELM327 is connected to again: [usual], or just what the Bluetooth stack needs after a dropout. */
    private fun pauseAfterElm(usual: Long): Long = if (elmHeld) BtLinkPlan.RETRY_PAUSE_MS.also { elmHeld = false } else usual

    /** The car has shown it is a Subaru: its SSM ROM, its VIN, or the driver's word. */
    private fun subaruKnown(): Boolean = Repo.settings.lastRomId.isNotEmpty() || Repo.settings.carKind == "subaru" ||
        Repo.settings.lastVin.let { v -> v.isNotEmpty() && runCatching { kg.forester.sg.data.Brands.get(this).isSubaru(v) }.getOrDefault(false) }

    /**
     * The car is another make for sure: the driver's word, or its VIN. Not [kg.forester.sg.data.CarKind.other], which one
     * OBD-II session without a VIN turns on: an old Subaru whose SSM was silent once would never be asked for it again.
     */
    private fun otherKnown(): Boolean = Repo.settings.carKind == "other" ||
        Repo.settings.lastVin.let { v -> v.isNotEmpty() && runCatching { kg.forester.sg.data.Brands.get(this).let { it.makeFromVin(v) != null && !it.isSubaru(v) } }.getOrDefault(false) }

    /** What else holds the Bluetooth radio, for the journal's line about a break. */
    @SuppressLint("MissingPermission")
    private fun btState(): String = runCatching {
        val a = (getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        fun on(profile: Int) = runCatching { a.getProfileConnectionState(profile) == android.bluetooth.BluetoothProfile.STATE_CONNECTED }.getOrDefault(false)
        "Bluetooth " + listOfNotNull(
            if (a.isEnabled) "on" else "off",
            "music connected".takeIf { on(android.bluetooth.BluetoothProfile.A2DP) },
            "phone connected".takeIf { on(android.bluetooth.BluetoothProfile.HEADSET) },
            "a search running".takeIf { runCatching { a.isDiscovering }.getOrDefault(false) },
            "the tyre sensors' scan on".takeIf { Repo.settings.tpms },
        ).joinToString(", ")
    }.getOrDefault("Bluetooth state unknown")

    private fun openOp2(op2: OpenPort2, kline: Boolean): SsmTransport =
        if (kline) Op2KLineTransport(op2).also { it.open() } else Op2CanTransport(op2).also { it.open(Repo.settings.canListen) }

    /** Addresses per request each ECU (by ROM) took this run of the service: kept over reconnects (see SsmClient.presetReadLimit). */
    private val ecuReadLimits = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Stream restarts each ECU let pass in silence (see the fast poll in [session]). The ROMs whose stream fell silent
     * twice in a drive are kept in [Settings.fastPollOffRoms] so an app restart inside that drive doesn't try them
     * again; the next drive does.
     */
    private val streamRestarts = StreamRestarts(
        load = { Repo.settings.fastPollOffRoms },
        save = { Repo.settings.fastPollOffRoms = it },
        retries = { Repo.fastPollRetry.value },
    )
    private var fastPollRetrySeen = 0
    /** «capability bits set by hand» told in this run, per ROM and bits. */
    private val capsTold = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    /** The pause before a stream restart per ROM (see [RestartPause]). */
    private val restartPause = RestartPause(load = { Repo.settings.streamPauses }, save = { Repo.settings.streamPauses = it })
    /** ECUs that let a request pass now and then, by ROM (see [LostRequests]). */
    private val lostRequests = LostRequests { android.os.SystemClock.elapsedRealtime() }
    /** How the bytes of the stream's starts go out to an ECU that loses some (see [StartPace]). */
    private val pacedStart by lazy { PacedStart(StartPace(load = { Repo.settings.startPace }, save = { Repo.settings.startPace = it })) { SsmTrace.log(it, keep = true) } }
    /** What the stream and plain requests have each given per ROM (see [ModeScore]). */
    private val modeScore = ModeScore(load = { Repo.settings.streamModeScores }, save = { Repo.settings.streamModeScores = it })
    /**
     * ROMs that went mute in this drive (really: the ECU answered again after it, see [MuteSeen]): on them the recovery
     * starts at the first unanswered request (see [muteEarly]), not after 2.5 s of the same request sent again (95 % of
     * those failed).
     */
    private val muteSeen = MuteSeen { android.os.SystemClock.elapsedRealtime() }
    /** ECUs whose stream never gave a frame, connection after connection in this run (see [StreamNever]). */
    private val streamNever = StreamNever()

    /** ECUs (by ROM) that went mute on a plain cable this run of the service: the long gap from the next connection's start (KLineTransport.longGap). */
    private val longGapRoms = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>()) // newKeySet needs API 24

    /** The K-line is another device's (Настройки, «На линии другой прибор»): the transport only listens. */
    private fun syncListenOnly(t: SsmTransport?) {
        val kl = t as? kg.forester.sg.ssm.KLineTransport ?: return
        val shared = Repo.settings.lineShared
        if (kl.listenOnly != shared) { kl.listenOnly = shared; SsmTrace.log("K-line: ${if (shared) "listening only, another device on it" else "ours again"}") }
    }

    /** A plain KKL cable, the engine unit mute on it although the line is live: see [recoverMute]. */
    private fun ecuMuteOnLine(t: SsmTransport?) = t is kg.forester.sg.ssm.KklTransport && t.ecuMute()

    /**
     * An ECU that went mute earlier in this drive ([muteSeen]) left a request unanswered on a live line (our echo came
     * back): the recovery starts now. A41009 logs: the same request sent again 4-8 ms after a timeout failed 95 % of the
     * time (Z259PJUQ 1314 of 1375), and the ladder waited 2.5 s of those. One that loses single requests as well
     * ([lostRequests]) has let as many of them pass in a row as a start of its stream is sent.
     */
    private fun muteEarly(t: SsmTransport?, rom: String): Boolean {
        val k = t as? kg.forester.sg.ssm.KklTransport ?: return false
        return muteSeen.recent(rom) && k.echoedLately() && (!lostRequests.lossy(rom) || k.ignoredRequests >= StreamPlan.RESENDS_LOSSY)
    }

    /** The steps tried on a mute, and how each went per ROM this run (see [MuteLadder]). */
    private val muteLadder = MuteLadder()

    /**
     * A cable known as a KKL whose gentle session heard no echo (see GentleConnect.holds): the next open asks it the
     * ELM327 question after all. [elmAskedAgain]: the cables asked so, once each per run of the service.
     */
    @Volatile private var elmAskAgain: String? = null
    private val elmAskedAgain = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** When the last sample with the engine turning (rpm above 0) came, by [kg.forester.sg.data.Mono]. */
    @Volatile private var engineSeenMs = 0L

    /** The engine ran up to the ECU's silence: a mute may be real; with it stopped the silence is the key's. */
    private fun engineRanBefore(silentForMs: Long): Boolean {
        val now = kg.forester.sg.data.Mono.ms()
        return engineSeenMs > 0 && now - silentForMs - engineSeenMs <= ENGINE_RAN_MS
    }

    /** The ECU silent for this long by [t]'s clock (0 when it has never answered). */
    private fun silentForMs(t: SsmTransport?): Long =
        (t as? kg.forester.sg.ssm.KLineTransport)?.ecuSilentForMs() ?: 0L

    /**
     * The engine unit mute on a live line in the middle of polling (see [ecuMuteOnLine]): brought back without leaving
     * the connection, by the steps of [MuteLadder]. True when it answers again (the poll goes on); false when it stays
     * silent, or when the head unit says the ignition is off ([UnitPower]: no line reset for that). [held] is told when
     * the line was held low, so the silent rounds after a failure don't hold it again.
     */
    private suspend fun recoverMute(client: SsmClient, rom: String, probe: Int, held: () -> Unit): Boolean {
        val kl = client.transport as? kg.forester.sg.ssm.KLineTransport ?: return false
        val silent = silentForMs(kl)
        if (UnitPower.state.keyOff(silent)) {
            SsmTrace.log("ECU silent after the head unit's ACC off (or its screen going off with it): the ignition, no line reset")
            return false
        }
        // a mute or the key turned off: known when the ECU answers again (see MuteSeen)
        muteSeen.trying(rom)
        Repo.linkRecovering.value = true
        try {
            return recoverMuteSteps(client, kl, rom, probe, held).also { if (it) muteSeen.back(rom) }
        } finally { Repo.linkRecovering.value = false }
    }

    private suspend fun recoverMuteSteps(client: SsmClient, kl: kg.forester.sg.ssm.KLineTransport, rom: String, probe: Int, held: () -> Unit): Boolean {
        val t0 = System.currentTimeMillis()
        val tried = ArrayList<String>()
        // each step and how it went: the ladder learns from a mute only once the ECU is back (see MuteLadder.episode)
        val results = ArrayList<Pair<MuteLadder.Step, Boolean>>()
        // the connection's line (ROM · cable) back once the ECU answers: the poll goes on under it
        val message = Repo.linkMessage.value
        for (step in muteLadder.steps(rom)) {
            if (!scope.isActive) return false
            // the unit may say ACC off while the cheap steps ran (the key turned on to LOCK after the ECU went silent):
            // then no line held low
            if (step == MuteLadder.Step.LINE_LOW && UnitPower.state.keyOff(silentForMs(kl))) {
                SsmTrace.log("ECU mute: ${tried.joinToString(", ")}, then the head unit's ACC off (or its screen off): the ignition, no line reset")
                return false
            }
            val ok = when (step) {
                MuteLadder.Step.RESEND -> {
                    delay(MuteLadder.PAUSE_MS)
                    EcuLink.mutex.withLock { client.read(intArrayOf(probe)) } != null
                }
                MuteLadder.Step.INIT -> EcuLink.mutex.withLock { initAgain(client, rom, quick = true) }
                MuteLadder.Step.LINE_LOW -> {
                    Repo.linkMessage.value = "ЭБУ молчит, сбрасываю K-линию…"
                    val low = EcuLink.mutex.withLock { kl.holdLineLow(MuteLadder.LINE_LOW_MS) }
                    if (low) { held(); kl.heardEcho = false; delay(300) }
                    low && EcuLink.mutex.withLock { initAgain(client, rom) }
                }
            }
            results += step to ok
            tried += step.title + if (ok) " answered" else " silent"
            if (ok) {
                muteLadder.episode(rom, results)
                Repo.linkMessage.value = message
                SsmTrace.log("ECU mute: ${tried.joinToString(", ")}, back in ${System.currentTimeMillis() - t0} ms")
                return true
            }
        }
        SsmTrace.log("ECU mute: ${tried.joinToString(", ")} (${System.currentTimeMillis() - t0} ms)")
        return false
    }

    /** One init request (no second try): true when the same ECU ([rom]) answers it. */
    private fun initAgain(client: SsmClient, rom: String, quick: Boolean = false): Boolean {
        val kl = client.transport as? kg.forester.sg.ssm.KLineTransport
        val ask = byteArrayOf(0xBF.toByte())
        val data = (if (quick && kl != null) kl.exchange(SsmClient.ECU, ask, kl.initWaitMs) else client.transport.exchange(SsmClient.ECU, ask)) ?: return false
        return data.size >= 9 && data[0] == 0xFF.toByte() && data.copyOfRange(4, 9).toHex() == rom
    }

    private suspend fun stopStream(client: SsmClient) = EcuLink.mutex.withLock { client.stopStream() }

    /** Starts the stream of [addrs] for ROM [rom], its bytes sent the way [pacedStart] says; [whole]: the full list, not the dyno's or the last tries' short one. */
    private suspend fun startStream(client: SsmClient, rom: String, addrs: IntArray, whole: Boolean, frames: Channel<ByteArray>): Boolean {
        val pace = pacedStart.begin(rom, lostRequests.lossy(rom), (client.transport as? kg.forester.sg.ssm.KLineTransport)?.paces == true,
            engineRanBefore(silentForMs(client.transport)), whole)
        return EcuLink.mutex.withLock { client.startStream(addrs, pace) { frames.trySend(it) } }
    }

    /** What follows from a stream that fell silent on [rom] (see StreamPlan.afterSilent), in the trace. */
    private fun logAfterSilent(rom: String, verdict: StreamPlan.AfterSilent, prefer: Boolean?, pause: Long, tcuGapMs: () -> Long) {
        val next = if (pause >= 0) ", the next restart after $pause ms" else ""
        when (verdict) {
            // fallen silent twice, but plain requests have given this ECU far less: the stream stays,
            // the restarts spared (no code look, the transmission once a minute)
            StreamPlan.AfterSilent.STAYS -> SsmTrace.log("fast poll: the ECU fell silent on a stream restart again, but " +
                "${modeScore.describe(rom)}: the stream stays$next")
            StreamPlan.AfterSilent.OFF -> SsmTrace.log("fast poll: the ECU fell silent on a stream restart again, plain requests for ROM $rom this drive" +
                if (prefer != null) " (${modeScore.describe(rom)})" else "")
            StreamPlan.AfterSilent.NOTED -> SsmTrace.log("fast poll: the ECU fell silent on a stream restart, transmission every ${tcuGapMs() / 1000} s$next")
            StreamPlan.AfterSilent.NOT_COUNTED -> Unit
        }
    }

    /** What a connection's stream carries beside the regular list, kept over its restarts. */
    private class StreamLoad {
        val extras = StreamExtras()
        /** It carries the watched list, or with that dropped the guard's few (see StreamExtras.guardIn). */
        var watched = false
        var guard = false
        /** The camshafts' other sides in it: 2 with the valves' currents, 1 the angles alone, 0 none (see StreamExtras.sides). */
        var sides = 0
        /** How many addresses of the rest of the watched list (see StreamExtras.moreRoom). */
        var more = 0
        /** Something of the watched list is not in the stream and is read apart from it. */
        var apart = false
        /** The last whole frame: its addresses, bytes and time (see [streamList]). */
        var frame: Triple<IntArray, ByteArray, Long>? = null
        /** The watched ones that are not in the stream: last read apart, and whether their list is a new one. */
        var readMs = 0L
        var isNew = true
        /** The stream is down for a part of the codes' look: the watched ones wait for the next stop (see CodeParts). */
        var codesStop = false
        /** When the watched list was left out of the stream (elapsed ms), and when this stream was started. */
        var droppedAtMs = 0L
        var startMs = 0L

        fun none() { watched = false; guard = false; sides = 0; more = 0 }

        /** A frame came on this stream. */
        fun framed() = extras.framed(watched, guard, sides > 0, more)

        /** It gave none and was stopped after [run] of them: whether that is put down to what goes beside the regular list. */
        fun silent(run: Int): Boolean = extras.silent(watched, run, guard, sides, more)
    }

    /** How many of a watched list streamed beside the guard's few and how many didn't (StreamExtras.moreKnown). */
    private val streamMore = StreamMoreMemory(load = { Repo.settings.streamMore }, save = { Repo.settings.streamMore = it })

    /**
     * The addresses of the stream about to start on [rom]: the regular ones [addrs] and what goes with them (into [load]).
     * The watched ones left out of it are read here. [was]: the list of the stream before. Out of [session], which with
     * all of it had grown past the 64 KB a method may have.
     */
    private suspend fun streamList(client: SsmClient, rom: String, addrs: IntArray, was: IntArray, load: StreamLoad, fragile: Boolean): IntArray {
        // a list already read on its own needs no second read after each transmission request: that
        // would leave the stream silent for one more request every N × 250 ms
        // (the ones left out of the stream are read here each time it starts)
        // everything comes in each frame now, nothing waits for its turn
        kg.forester.sg.data.RrAge.turnMs = 0L
        load.extras.before = watchKey(rom, ecuWatch.addresses) in streamedWatch
        if (load.extras.moreOk > 0 || load.extras.moreBad > 0) streamMore.found(rom, ecuWatch.addresses, load.extras.moreOk, load.extras.moreBad)
        else streamMore.of(rom, ecuWatch.addresses)?.let { (ok, bad) -> load.extras.moreKnown(ok, bad) }
        if (load.extras.backIn(if (fragile) 0L else android.os.SystemClock.elapsedRealtime() - load.droppedAtMs))
            SsmTrace.log("fast poll: the watched addresses back in the stream once: " +
                if (load.extras.before) "they streamed in an earlier connection" else "a second try")
        // (not at each of them: with the transmission's turns every few seconds that was one more
        // request of a quarter second each time, 4QGQ9K3N on beta24)
        val codesStop = load.codesStop
        load.codesStop = false
        if (StreamPlan.apartAtStart(ecuWatch.answers && !load.extras.dropped, load.apart, load.startMs - load.readMs, load.isNew, codesStop)) {
            // what the stream has just brought (the guard's few of them) is not asked for again
            val had = load.frame?.takeIf { ecuWatch.answers && it.first === was && load.startMs - it.third in 0L..FRAME_FRESH_MS }
            if (had != null) ecuWatch.pollAlongside(client, had.first, had.second) else ecuWatch.poll(client)
            if (!ecuWatch.answers && lostRequests.lossy(rom)) ecuWatch.poll(client)
            load.readMs = System.currentTimeMillis()
            load.isNew = false
        }
        val inStream = ecuWatch.answers && !load.extras.dropped
        val want = if (inStream) ecuWatch.addresses.count { it !in addrs } else 0
        val room = (client.transport.maxReadAddrs - addrs.size).coerceAtLeast(0)
        val extra = if (inStream) ecuWatch.extraFor(addrs, room) else IntArray(0)
        if (extra.size < want) SsmTrace.log("fast poll: ${want - extra.size} watched addresses left out")
        // the rest read apart (once a minute on a fragile ECU): the knock and boost roles stream on
        val guardExtra = if (load.extras.guardIn()) ecuWatch.provenFor(addrs, guard.streamRoles(),
            minOf(room, StreamExtras.GUARD_ROOM)) else IntArray(0)
        load.watched = extra.isNotEmpty()
        load.guard = guardExtra.isNotEmpty()
        // the other camshafts beside the right intake, which streams: a byte each (RrAge)
        val sidesRoom = minOf(room - guardExtra.size, StreamExtras.SIDES_ROOM)
        fun sidesOf(level: Int) = if (load.extras.guardIn() && sidesRoom > 0) ecuWatch.provenFor(addrs + guardExtra, guard.sideRoles(level), sidesRoom) else IntArray(0)
        val sidesExtra = sidesOf(load.extras.sides)
        load.sides = if (sidesExtra.isEmpty()) 0 else if (sidesExtra.size > sidesOf(1).size) 2 else 1
        val few = addrs + extra + guardExtra + sidesExtra
        // and as many of the rest as this ECU turns out to stream, the most wanted first
        val moreRoom = minOf(room - guardExtra.size - sidesExtra.size, load.extras.moreRoom(ecuWatch.addresses.count { it !in few }, fragile))
        val moreExtra = if (moreRoom > 0) ecuWatch.provenFor(few, guard.streamMore(ecuWatch.params, ecuWatch.ticked), moreRoom) else IntArray(0)
        load.more = moreExtra.size
        if (moreExtra.size > load.extras.moreOk) SsmTrace.log("fast poll: ${moreExtra.size} more of the watched addresses tried in the stream (${few.size + moreExtra.size} in all)")
        val all = few + moreExtra
        load.apart = ecuWatch.addresses.any { it !in all }
        return all
    }

    /** A stream of [inAll] addresses, [regular] of them the regular list, gave no frame: what is left out of the next one. */
    private fun logLeftOut(load: StreamLoad, inAll: Int, regular: Int) {
        if (load.more > load.extras.moreOk) SsmTrace.log("fast poll: no frame with $inAll addresses, back to ${inAll - load.more + load.extras.moreOk}", keep = true)
        else if (!load.watched && load.sides > 0) SsmTrace.log("fast poll: no frame with ${inAll} addresses, " +
            if (load.extras.sides > 0) "the AVCS valves' currents read apart" else "the AVCS sides read apart", keep = true)
        else SsmTrace.log("fast poll: no frame with ${inAll - regular} ${if (load.watched) "watched" else "guard"} " +
            "addresses in the stream (${inAll} in all), streaming the regular ${regular}, " +
            if (load.watched) "the watched ones read apart" else "the guard's read apart with the watched ones")
    }

    /**
     * One adapter session: find the bus the ECU answers on, init it, then poll until the cable or ECU goes away.
     * [open] makes a transport for the K-line (true) or CAN (false). [obd], when the adapter can do it, makes a
     * standard OBD-II link that is tried after a full round of silence on SSM.
     */
    private suspend fun session(
        klineOnly: Boolean = false,
        obd: (() -> ObdLink?)? = null,
        open: (Boolean) -> SsmTransport,
    ) {
        val buses = when {
            klineOnly -> listOf(true) // a KKL cable has no CAN
            Repo.settings.bus == "kline" -> listOf(true)
            Repo.settings.bus == "can" -> listOf(false)
            else -> listOf(true, false)
        }
        var busIdx = 0
        var lineMode = 0
        var silentRounds = 0
        // the K-line OBD try (its init pulses the line with breaks): when it last ran, and whether this round heard an echo
        var obdTriedMs = 0L
        var echo = false
        // the ECU answered in this session, and the current silent round heard our echo: see the reopen below
        var ecuSpoke = false
        var roundEcho = false
        // silent rounds in a row without our echo: maybe no cable at all but the SensorBox (a Nano's CH340), see below
        var noEchoRounds = 0
        /** The reason «K-line OBD try skipped» was last logged with in this connection. */
        var obdSkipTold = ""
        // that the engine unit was asked for at the other addresses is logged once per connection
        var othersTold = false
        // the K-line already held low once for that silent ECU: the next silent round reopens the cable
        var lineHeldLow = false
        // the pre-1999 SSM1 probes of this session (1953 baud GET_ID, see SsmP1Probe.Policy)
        var ssmP1Probes = 0
        // the standard OBD-II try of this session found nothing either: the message says both
        var obdFailed = false
        obdBare = false
        // the head unit's ACC off told once per session (see UnitPower)
        var accTold = false
        // «Бережное подключение»: a known SSM2 car, no other protocol checked (see GentleConnect)
        val gentle = GentleConnect.on(Repo.settings.gentleConnect, Repo.settings.lastRomId)
        // and the DTR/RTS levels kept as they are once this cable has had an answer on them (kklLines). Not before: a
        // cable with a chip inside on a car known from an older version (nothing remembered yet) still finds its levels
        val levelsKept = gentle && openDevice?.let { Repo.settings.kklLines(it) } != null
        var transport: SsmTransport? = null
        var transportKline = true
        // demo switched on: leave the car (the demo loop takes over)
        while (scope.isActive && !Repo.settings.demo && SensorBoxLink.ecuLease?.permitted != false) {
            // a call on the head unit: the cable is let go (see callPause), the loop above waits for the call's end
            if (letGo()) return
            val kline = buses[busIdx % buses.size]
            if (transport == null || transportKline != kline) {
                transport?.close()
                transport = null
                transport = open(kline)
                transportKline = kline
                (transport as? kg.forester.sg.ssm.KLineTransport)?.engine = Repo.settings.engineAddr
                syncListenOnly(transport)
                // a laptop or a gauge already polling: heard before our first request, not garbled by it
                // (the whole second only where the line is not silent, or another tester was ever heard on this car's)
                if (transport is kg.forester.sg.ssm.KLineTransport && !transport.listenOnly) {
                    delay(LISTEN_QUICK_MS)
                    if (transport.heardAny || Repo.settings.testerHeard) delay(LISTEN_FIRST_MS - LISTEN_QUICK_MS)
                    // or the ECU still streaming what an earlier run asked for: stopped before the init collides with it
                    EcuLink.mutex.withLock { transport.stopLeftoverStream() }
                }
            }
            syncListenOnly(transport)
            val client = SsmClient(transport)
            EcuLink.client = client
            // a laptop already on the line: listen to it before we even say hello
            if (transport.passive) { passiveRound(transport, EcuParams.pollAddresses, emptySet()); continue }
            val answer = EcuLink.mutex.withLock {
                client.init() ?: (transport as? kg.forester.sg.ssm.KLineTransport)?.let { k ->
                    val more = kg.forester.sg.ssm.EngineAddr.others(k.engine, Repo.settings.lastRomId.isNotEmpty(), k.heardEcho, silentRounds, kg.forester.sg.data.CarKind.other.value)
                    val at = k.engine
                    client.initAt(more).also {
                        if (more.isNotEmpty() && !othersTold) { othersTold = true; SsmTrace.log("K-line: no engine unit at %02X, asked at %s too: ${if (it == null) "silence" else "an answer"}".format(at, more.joinToString(" ") { a -> "%02X".format(a) })) }
                    }
                }
            }
            if (answer == null && transport.passive) continue
            // no answer to the diagnostics, but the bus talks by itself: show what it says
            if (answer == null && !kline && canOnlyPossible()) {
                canOnlyRound()
                continue
            }
            if (answer == null) {
                Repo.link.value = LinkState.NO_ECU
                // not «Subaru only»: another make is read over standard OBD-II, tried below, and a Subaru with the
                // ignition off (F87H4RUJ, ROM 3D04EA4605) was told it was none
                val kl0 = transport as? kg.forester.sg.ssm.KLineTransport
                // by what the line showed: no echo (the cable not on a live line), the echo and silence, or no echo to go by
                Repo.linkMessage.value = NoAnswerText.of(client.transport.name, kl0?.let { echo || it.heardEcho }, obdFailed, obdBare, elmNow?.ignoresBypass == true)
                tracker.tick(System.currentTimeMillis())
                // the head unit said ACC off: the ignition, not a mute. A quiet init now and then until the ECU answers
                // or ACC comes back: no line held low, no DTR/RTS, no other protocol, no reopen (V88XSF67)
                if (kl0 != null && klineOnly && UnitPower.state.keyOff(silentForMs(kl0))) {
                    if (!accTold) { accTold = true; SsmTrace.log("ECU silent after the head unit's ${if (UnitPower.state.accIsOff) "ACC off" else "screen off"}: an init every ${ACC_OFF_INIT_MS / 1000} s, nothing else until it answers or the unit says otherwise") }
                    Repo.linkMessage.value = "Зажигание выключено (по сигналу магнитолы): жду ЭБУ"
                    kl0.heardEcho = false
                    delay(ACC_OFF_INIT_MS)
                    continue
                }
                // next: other DTR/RTS levels for a cable with a chip inside, else the other bus. A known SSM2 car with
                // «Бережное подключение» keeps the levels this cable answered on (the rounds count on as before), while
                // the cable is heard on the line (see GentleConnect.holds)
                val modes = transport.lineModes
                val roundDone = if (modes > 1) {
                    ++lineMode
                    if (!GentleConnect.holds(levelsKept, noEchoRounds)) transport.setLineMode(lineMode)
                    lineMode % modes == 0
                } else {
                    busIdx++
                    busIdx % buses.size == 0
                }
                if (roundDone) silentRounds++
                val kl = transport as? kg.forester.sg.ssm.KLineTransport
                if (kl?.heardEcho == true) { echo = true; roundEcho = true }
                // no echo round after round: the box loop asks the device whether it is the SensorBox (once per wake)
                if (roundDone && klineOnly) noEchoRounds = if (roundEcho) 0 else noEchoRounds + 1
                if (roundDone && klineOnly && SensorBoxLink.ecuNoEcho(noEchoRounds)) return
                // «Бережное подключение» skipped the ELM327 question for a cable known as a KKL; one that echoes nothing
                // may be an ELM327 on the same USB chip now (VID:PID is all the key there is): asked once per run of the
                // service, on the next open
                val kklNow = transport as? kg.forester.sg.ssm.KklTransport
                if (roundDone && gentle && !GentleConnect.holds(gentle, noEchoRounds) && kklNow != null && !kklNow.openPort13 &&
                    !kklNow.listenOnly && Repo.settings.adapter == "auto") {
                    val id = openDevice
                    if (id != null && Repo.settings.usbKind(id) == 0 && elmAskedAgain.add(id)) {
                        SsmTrace.log("KKL $id: no echo for $noEchoRounds rounds, asking once whether it is an ELM327 after all")
                        elmAskAgain = id
                        return
                    }
                }
                // a KKL cable echoing on a live line, the ECU that spoke a minute ago silent to every request: on a
                // Legacy BP with an FTDI cable it stayed so for minutes and answered at once after the cable was
                // plugged in again. Reopening the USB device alone did not wake it (beta24 logs): the re-plug also leaves the
                // K-line low for seconds (TxD of an unpowered chip at 0), which seems to be what resets the ECU's serial
                // port. So hold the line low the same way first, then, if it is still silent, reopen the cable.
                if (roundDone && klineOnly && ecuSpoke && roundEcho && !lineHeldLow) {
                    lineHeldLow = true
                    Repo.linkMessage.value = "ЭБУ молчит, сбрасываю K-линию…"
                    if (kl?.holdLineLow(2500) == true) {
                        SsmTrace.log("ECU silent while the cable echoes: K-line held low 2.5 s")
                        roundEcho = false
                        kl.heardEcho = false
                        delay(500)
                        continue
                    }
                }
                if (roundDone && klineOnly && ecuSpoke && roundEcho) {
                    SsmTrace.log("ECU silent while the cable echoes: reopening the cable")
                    Repo.linkMessage.value = "ЭБУ молчит, переподключаю кабель…"
                    return
                }
                // the same for a car that is silent from the start of the app, not only after it has spoken (see SilentStart)
                if (roundDone && klineOnly && !ecuSpoke) {
                    val known = Repo.settings.lastRomId.isNotEmpty() && !kg.forester.sg.data.CarKind.other.value && kl?.listenOnly != true
                    when (silentStart.next(known, roundEcho)) {
                        SilentStart.Step.LINE_LOW -> {
                            Repo.linkMessage.value = "ЭБУ молчит, сбрасываю K-линию…"
                            if (kl?.holdLineLow(2500) == true) {
                                SsmTrace.log("ECU silent since the start while the cable echoes: K-line held low 2.5 s", keep = true)
                                roundEcho = false
                                kl.heardEcho = false
                                delay(500)
                                continue
                            }
                        }
                        SilentStart.Step.REOPEN -> {
                            SsmTrace.log("ECU silent since the start while the cable echoes: reopening the cable", keep = true)
                            Repo.linkMessage.value = "ЭБУ молчит, переподключаю кабель…"
                            return
                        }
                        null -> Unit
                    }
                }
                val echoThisRound = roundEcho
                if (roundDone) roundEcho = false
                // the K-line OBD init (fast and 5-baud, the line pulsed with breaks) only on a live K-line: the cable heard its
                // own SSM requests back (no echo: the ignition off, or not a K-line at all but a head unit's own USB-serial
                // chip, which pulses hung the USB of some units), never for a Subaru that has spoken SSM through this app
                // (its silence is the ignition off) unless the car is marked as another make now (CarKind: the setting, its
                // VIN; a Subaru's ROM from before stays remembered), and at most every two minutes
                val obdOk = kl == null || (echo && (Repo.settings.lastRomId.isEmpty() || kg.forester.sg.data.CarKind.other.value) &&
                    System.currentTimeMillis() - obdTriedMs > 120_000)
                if (roundDone) {
                    kl?.heardEcho = false
                    // once per connection and reason: every round it was 0.6 % of the journal's lines
                    val why = "echo $echo, SSM car ${Repo.settings.lastRomId.isNotEmpty()}"
                    if (kl != null && !obdOk && why != obdSkipTold) { obdSkipTold = why; SsmTrace.log("K-line OBD try skipped: $why") }
                }
                // a car known as another make (CarKind): OBD-II at the first silent init, not after a whole round of SSM
                val otherFirst = !obdFailed && kg.forester.sg.data.CarKind.other.value && silentRounds == 0
                if (obd != null && obdOk && ((roundDone && (silentRounds == 1 || silentRounds % 3 == 0)) || otherFirst)) {
                    if (kl != null) obdTriedMs = System.currentTimeMillis()
                    echo = false
                    // the OBD link sets the adapter up its own way; SSM starts afresh after it
                    transport.close()
                    transport = null
                    EcuLink.client = null
                    Repo.linkMessage.value = "SSM молчит, пробую стандартный OBD-II…"
                    val link = runCatching { obd() }.onFailure { SsmTrace.log("obd: $it") }.getOrNull()
                    if (link != null && obdSession(link)) { silentRounds = 0; obdFailed = false } else obdFailed = true
                    continue
                }
                // Nothing from SSM2 (4800 baud) for a full round on a plain USB serial cable: ask SSM1 (1953 baud 8E1).
                // The pre-1999 units (GC8/GF8 and SF5 up to 1998, early Legacy, SVX, L-series/XT) speak only that, on
                // the OBD socket's pins 12 and 13 with separate lines, so the cable for them hears no echo: then the first
                // few silent rounds and every fifth after them, else now and then (SsmP1Probe.Policy). It takes the round's 3 s pause, so a usual car
                // with the ignition off waits no longer. Up to 1.0-beta14 it came once a session after two rounds and
                // failed at once on an FTDI (a second reader on the port, see SsmP1Client). The transport stays open,
                // its reader lent. An OpenPort 1.3 sits on the K-line only and can't reach those pins; a line that is
                // another device's gets nothing sent.
                val p1Kkl = transport as? kg.forester.sg.ssm.KklTransport
                // not on a known SSM2 car with «Бережное подключение»: its 1953-baud bytes reach the other units too
                // (while the cable is heard on the line: an SSM1 car gives it no echo, see GentleConnect.holds)
                if (roundDone && p1Kkl != null && !p1Kkl.openPort13 && !GentleConnect.holds(gentle, noEchoRounds) &&
                    kg.forester.sg.ssm.SsmP1Probe.Policy.due(silentRounds, echoThisRound, ecuSpoke, p1Kkl.listenOnly, ssmP1Probes)) {
                    // a car already known to be SSM1: back to its own session (the ignition was off a while)
                    if (Repo.settings.ssm1Rom.isNotEmpty()) { SsmTrace.log("SSM2 silent, back to SSM1"); return }
                    ssmP1Probes++
                    val rom = EcuLink.mutex.withLock { kg.forester.sg.ssm.SsmP1Probe.run(p1Kkl, ssmP1Probes) }
                    if (rom.isNotEmpty()) {
                        Repo.settings.ssm1Rom = rom
                        Repo.linkMessage.value = "Найден старый ЭБУ (SSM1), ROM $rom: подключаюсь…"
                        return
                    }
                    continue
                }
                delay(if (roundDone) 3000 else 300)
                continue
            }
            silentRounds = 0
            silentStart.reset()
            // the cable is on the line: its silent rounds without an echo start again from none (GentleConnect.holds)
            noEchoRounds = 0
            ecuSpoke = true
            lineHeldLow = false
            obdFailed = false
            obdBare = false
            (transport as? kg.forester.sg.ssm.KLineTransport)?.engine?.let { a ->
                if (a != Repo.settings.engineAddr) { Repo.settings.engineAddr = a; SsmTrace.log("K-line: the engine unit is at address %02X, asked there first from now on".format(a), keep = true) }
            }
            accTold = false
            UnitPower.state.ecuAnswered()
            elmNote?.ssmAnswered()
            // the DTR/RTS levels this cable got the answer on: the next connection opens with them (see kklLines)
            (transport as? kg.forester.sg.ssm.KklTransport)?.let { k ->
                val id = openDevice
                if (id != null && !k.fixedLines && Repo.settings.kklLines(id) != k.lineMode) { Repo.settings.setKklLines(id, k.lineMode); SsmTrace.log("KKL $id: answered on line levels ${k.levels}, kept for the next connections") }
            }
            Repo.obdMode.value = false
            // an SSM2 car on this cable now: the old one remembered goes, or every connection would ask SSM1 first
            if (Repo.settings.ssm1Rom.isNotEmpty()) Repo.settings.ssm1Rom = ""
            if (Repo.oldUnitCards.value.isNotEmpty()) Repo.settings.oldUnitCards = emptyList()
            // with the sensors the driver says this ECU has although its list leaves them out (old JECS)
            val capsSeen = Repo.capsVersion.value
            val gentlePoll = Repo.settings.gentlePoll
            (transport as? kg.forester.sg.ssm.KLineTransport)?.sparseGapMs = if (gentlePoll) GENTLE_GAP_MS else 0L
            val init = kg.forester.sg.data.EcuCaps.apply(answer)
            // once per set of bits in this run, not at every reconnect (0.6 % of the journal's lines)
            if (init !== answer) kg.forester.sg.data.EcuCaps.forced(init.romId).joinToString(" ") { "${it.first}.${it.second}" }.let { bits ->
                if (capsTold.add("${init.romId} $bits")) SsmTrace.log("capability bits set by hand: $bits")
            }
            // a limit set on purpose (the cable drops off USB on long frames) is never tried whole again
            if (gentlePoll) { client.presetReadLimit(kg.forester.sg.ssm.SsmClient.MIN_SPLIT, reprobe = false); SsmTrace.log("gentle exchange: by ${client.ecuReadLimit} addresses, " +
                "$GENTLE_GAP_MS ms of quiet between requests, no stream, no codes, no probes") }
            else ecuReadLimits[init.romId]?.let { client.presetReadLimit(it, reprobe = init.romId !in usbGuiltyRoms); SsmTrace.log("ECU: reading by ${client.ecuReadLimit}, as learnt earlier") }
            (transport as? kg.forester.sg.ssm.KLineTransport)?.let { kl ->
                if (init.romId in longGapRoms && !kl.longGap) { kl.longGap = true; SsmTrace.log("K-line: the long gap before each request, this ECU went mute earlier") }
            }
            kg.forester.sg.ssm.EcuParams.mafCounts = kg.forester.sg.ssm.RomFacts.mafCounts(init.romId)
            Repo.ecuInitRaw.value = answer
            Repo.ecuInit.value = init
            runCatching { carFromEcu(init.romId) }
            Repo.link.value = LinkState.CONNECTED
            val car = kg.forester.sg.ssm.EcuIds.car(this, init.romId)
            Repo.linkMessage.value = "ROM ${init.romId}" + (car?.let { " ($it)" } ?: "") + " · ${client.transport.name}"
            RomRaider.load(this)
            RomRaider.siblingOf(init.romId)?.let { SsmTrace.log("no extended parameters for ROM ${init.romId}, using sibling $it") }
            faultWatch.newConnection()
            Repo.checkEngine.value = null
            // a fragile ECU's codes are read before its stream starts (see StreamCare)
            codeParts.drop()
            codeWatch.newConnection(kg.forester.sg.data.Mono.ms(), StreamCare.fragile(init.romId, streamRestarts.silentCount(init.romId), Repo.settings.streamCare))
            // the ECU answers again: a recovery that failed a moment ago was a mute (the reconnect brought it back)
            muteSeen.answered(init.romId)
            SsmTrace.log("ECU init: SSM ${init.ssmId} ROM ${init.romId} caps ${init.capabilities.toHex(" ")}")
            activeRomId = init.romId
            ecuInitAtMs = android.os.SystemClock.elapsedRealtime()
            // the ECU answered through this cable: whatever timed out before is over
            writeTimeoutStreak = 0
            openDevice?.let { ecuDevices += it }
            guard.romIam = EngineGuard.RomIam()
            Repo.vin.value = vins[init.romId]?.takeIf { MuteMemory.recent(it.second, ecuInitAtMs) }?.first.orEmpty()
            val chosen = choosePollAddresses(client, init)
            if (chosen == null) {
                Repo.link.value = LinkState.ERROR
                Repo.linkMessage.value = "ЭБУ ${init.romId} ответил на init, но не отдаёт параметры"
                delay(3000)
                continue
            }
            val addrs = chosen.addrs
            Repo.pollAddresses.value = addrs.size
            ecuWatch.setup(init)
            handBits.setup(answer, init, addrs, ecuAvail, RomRaider.load(this))
            tcuWatch.clear()
            // boost once seen on this ROM counts from the start: the boost cards must not leave at every connection
            val ecuSaysTurbo = kg.forester.sg.ssm.EngineId.turbo(this, init, Repo.settings.boostRom == init.romId)
            Repo.settings.carTurbo = kg.forester.sg.data.HomeLayout.carHasTurbo(true, ecuSaysTurbo, false, false)
            // an engine without a turbo on the untouched factory screen: no empty boost cards
            if (Repo.settings.homeTiles.isEmpty() && !ecuSaysTurbo) {
                Repo.settings.homeTiles = kg.forester.sg.data.HomeLayout.atmoDefault()
            }
            val afSensor = EcuParams.reported(init, EcuParams.AF_SENSOR)
            val unsupported = EcuParams.unsupported(init, addrs)
            if (unsupported.isNotEmpty()) SsmTrace.log("not supported by this ECU, ignored: ${unsupported.joinToString(" ") { "%02X".format(it) }}")
            // and what a hand-set capability bit lets in, while it is looked at or once it answered only 0xFF (HandBits)
            val skip = handBits.skipping(unsupported)
            // the dyno's short list leaves out only what was found junk: a value still looked at is read on (and hidden)
            val dynoSkip = handBits.skippingJunk(unsupported)
            var failures = 0
            var cycle = 0
            tcuAddrs = null; tcuMisses = 0; tcuAnswered = false; tcuNoFwd = false; tcuInEngine = null; Repo.tcuShared.value = false
            tcuNextTryMs = 0
            SsmTrace.polling = true
            // «fast poll» (K-line): the ECU sends the values by itself, three times as often; off for this connection
            // when it doesn't, and for this ROM when its restarts have fallen silent (see StreamRestarts) or the host
            // kernel errored out on the big stream-init TX earlier in this run (see [usbGuiltyRoms])
            // the Fast Poll switch turned on again: this run's USB blame goes too (the stream restarts' count goes in off())
            Repo.fastPollRetry.value.let { if (it != fastPollRetrySeen) { fastPollRetrySeen = it; usbGuiltyRoms.clear(); streamBlame.clear(); earlyBlame.clear(); streamNever.clear(); streamMore.clear() } }
            val usbGuilty = init.romId in usbGuiltyRoms
            val never = streamNever.off(init.romId)
            val restartsOff = streamRestarts.off(init.romId)
            // its restarts fell silent this drive, but plain requests have given this ECU far less than the stream did
            // (the A41009: 0.6-0.9 samples a second against 12): the stream again, the restarts spared (StreamCare)
            val plan = StreamPlan.atConnection(restartsOff, usbGuilty, never, modeScore.preferStream(init.romId))
            val scoreSaysStream = plan.byScore
            val streamOff = plan.off
            if (scoreSaysStream && Repo.settings.streamOn) SsmTrace.log("fast poll: ROM ${init.romId}'s restarts fell silent this drive, " +
                "but ${modeScore.describe(init.romId)}: the stream again")
            var fast = Repo.settings.streamOn && transport is kg.forester.sg.ssm.KLineTransport && !streamOff
            if (streamOff && Repo.settings.streamOn) SsmTrace.log(
                if (usbGuilty) "fast poll: off for ROM ${init.romId}, host kernel errored out on stream earlier in this run, plain requests"
                else if (never) "fast poll: off for ROM ${init.romId} this drive, its stream gave no frame ${StreamNever.MAX} connections running, plain requests"
                else "fast poll: off for ROM ${init.romId} this drive, its stream restarts fell silent, plain requests"
            )
            val fastFrames = Channel<ByteArray>(Channel.CONFLATED)
            var fastAddrs: IntArray = addrs
            var fastFrameSeen = false
            var fastRun = 0
            // by the clock that never leaps, which starts at the unit's boot: «long ago» is far below 0
            var fastTcuMs = Long.MIN_VALUE / 2
            val load = StreamLoad()
            // the dyno on the screen, the pedal floored: the short list only, into the last full read (see DynoPoll)
            val dynoPoll = DynoPoll()
            var dynoFine = true
            var fastShort = false
            /** What the stream reads, or last read, when it isn't the short list. */
            var fullAddrs: IntArray = addrs
            /** Plain requests: the ticked parameters go in the regular read until that is refused (see joinRefused). */
            var joinWatch = true
            var joinRefused = 0
            /** A fragile ECU now (see [StreamCare]): its stream is spared the code look and most transmission reads. */
            fun fragileNow() = StreamCare.fragile(init.romId, streamRestarts.silentCountInDrive(init.romId), Repo.settings.streamCare)
            /** An ECU that lets a request pass now and then (see [LostRequests]): its starts are sent again, with no pause before them. */
            fun lossyNow() = lostRequests.lossy(init.romId)
            fun restartPauseMs() = if (lossyNow()) 0L else restartPause.pauseMs(init.romId)
            pacedStart.forget()
            client.onAnswered = { passed ->
                if (lostRequests.answered(init.romId, passed)) SsmTrace.log("K-line: ROM ${init.romId} lets single requests pass and answers the next, " +
                    "taken as lost bytes: its stream's starts are sent again up to ${StreamPlan.RESENDS_LOSSY} times", keep = true)
            }
            /** Starts of the stream with no frame, sent again since the last frame (see [StreamPlan.startAgain]). */
            var startTries = 0
            /** When the first of them went out. */
            var startedAtMs = 0L
            /** A cable of one address per request (ELM327): the moving gauges every round, the rest in turn (see SlowPoll). */
            val slow = client.transport.maxReadAddrs == 1
            client.wholeValues = { ecuWatch.wholeValues() }
            val slowPoll = SlowPoll(kline = !slow)
            slowPoll.onPlan = { kg.forester.sg.data.PollPace.plan.value = kg.forester.sg.data.PollPace.Plan(it, guard.roleAddresses()) }
            /**
             * Plain requests on a K-line cable: short ones, the needles in each and the rest in turn. For an ECU that lets
             * requests pass too (the A41009: about 0.5 % for every byte of one, 28 % of those for 20 addresses against 39 %
             * for its 31): the short one gets through more often, and the needles have five tries in the time of three.
             */
            val turns = slow || transport is kg.forester.sg.ssm.KLineTransport
            var slowTold = false
            /** The watched list as it was last answered in one request with the regular one: a miss then is a lost answer, not a refusal. */
            var joinedList: IntArray? = null
            /** Watched addresses refused in one request with the regular ones, read apart: last at (elapsed ms). */
            var apartAtMs = 0L
            /** Plain requests for the whole list: the misfire counters about once a second, not in every round (see SlowRound). */
            val slowRound = SlowRound()
            /** The transmission read in the stream only when there is a reason to stop it (see TcuCalm). */
            val tcuCalm = TcuCalm()
            /** When the watched addresses last left the stream, for their second try ([StreamExtras.backIn]). */
            /** The AVCS switches as last probed for in this connection (see [probeAvcs]); null: not yet. */
            var avcsAsked: Pair<Boolean, Boolean>? = null
            /** The ticked parameters in the stream: left out of it for this connection when they silence it (see StreamExtras). */
            val streamExtras = load.extras
            /** [Repo.fastPollRetry] as this connection last saw it: the switch on again tries the stream at once. */
            var retrySeen = Repo.fastPollRetry.value
            /** A mute ended by [recoverMute] with the engine running up to it: real, the long gap kept for this ROM. */
            var muteReal = false
            /** A silent stream restart counted for the mute going on: taken back if the ECU does not come back. */
            var restartCounted = false
            /** The stream was turned off in this connection by its silent restarts (not by the switch, a USB fault or no stream at all). */
            var fastOffByRestarts = streamOff && !usbGuilty && !never
            /** When a stream of this connection gave no frame (elapsed ms); -1: none did. */
            var noStreamAtMs = -1L
            /** Silent restarts running in this connection with not one frame between them. */
            var silentInRow = 0
            /** The stream is being started again after an interruption (its pause applies, see [RestartPause]). */
            var restarting = false
            /** Our requests stopped coming back off the line: the cable is reopened, not the K-line reset (see echoGone). */
            var cableQuiet = false
            /** The engine unit silent on our requests: the cable gone quiet, or a mute to bring back early (see [muteEarly]). */
            fun cableGone(): Boolean {
                val kl = transport as? kg.forester.sg.ssm.KLineTransport ?: return false
                if (!kl.echoGone() || UnitPower.state.keyOff(silentForMs(kl))) return false
                cableQuiet = true
                return true
            }
            /**
             * [cycle] when [recoverMute] last brought the ECU back. Its proof is one short read; a poll that still gets
             * no answer after it (an ECU that takes the short read only, a list it refuses as a whole) went mute and
             * «came back» again and again with the values frozen and no reconnect. A second mute with no poll answered
             * since is left to the reconnect, as before 1.0-beta20.
             */
            var recoveredAtCycle = -1
            // the read that chose the addresses is the first sample: until beta27 it was thrown away, and the VIN, the test
            // mode and the stream's start went before the first number (1.1 s of it on MM4VK3FK, 2026-12-25)
            chosen.raw?.let { raw ->
                val now = System.currentTimeMillis()
                logFirstRead(addrs, raw)
                if (turns) slowPoll.fill(addrs, addrs, raw, chosen.atMs)
                var snap = decodeEcu(addrs, raw, now, skip)
                if (!afSensor) snap = snap.copy(lambda = null)
                dynoPoll.noteFull(snap, now)
                onSnapshot(snap, now)
                cycle++
            }
            /** One plain round of the regular values between two of the connection's own questions: the needles go on. */
            suspend fun beat() {
                if (slow || client.transport.passive) return
                if (turns) {
                    slowPoll.wants = guard.pollWants(kline = true, ecuWatch.params, ecuWatch.ticked)
                    slowPoll.round = SlowPoll.roundFor(client.ecuReadLimit, gentlePoll)
                }
                val round = readPlain(client, addrs, if (turns) slowPoll else null) ?: return
                val now = System.currentTimeMillis()
                var snap = decodeEcu(addrs, round.raw, now, skip, round)
                if (!afSensor) snap = snap.copy(lambda = null)
                dynoPoll.noteFull(snap, now)
                onSnapshot(snap, now)
                cycle++
            }
            if (!gentlePoll) {
                runCatching { connectChecks(client, init, ::beat) }.onFailure { SsmTrace.log("connect checks: $it") }
                runCatching { readRomIam(client, init) }.onFailure { SsmTrace.log("rom iam: $it") }
                // a ROM no definition knows: its extended addresses looked for beside the polling (RomProbe)
                runCatching { RomProbeJob.start(scope, this, client, init) }.onFailure { SsmTrace.log("rom probe: $it") }
            }
            // what would stop the stream in its first seconds, asked before it starts: the watched values, the codes and
            // the transmission (three starts in ten seconds on MM4VK3FK, 2026-12-25, 2-2.5 s of nothing at each)
            if (fast && !gentlePoll && !client.transport.passive) {
                guard.pickRoles()
                ecuWatch.refresh()
                if (ecuWatch.addresses.isNotEmpty()) {
                    // one lost answer is not a refusal: asked once more
                    ecuWatch.poll(client)
                    if (!ecuWatch.answers) { beat(); ecuWatch.poll(client) }
                    load.readMs = System.currentTimeMillis()
                    load.isNew = !ecuWatch.answers
                    beat()
                }
                codeWatch.beforeStream(kg.forester.sg.data.Mono.ms())
                checkCodes(streaming = false, fragile = fragileNow(), between = ::beat)
                if (Repo.settings.gearbox != "mt") {
                    beat()
                    val at = System.currentTimeMillis()
                    pollTcu(client, at)
                    fastTcuMs = kg.forester.sg.data.Mono.ms()
                    tcuCalm.read(fastTcuMs, Repo.tcu.value?.takeIf { it.timeMs == at })
                    beat()
                }
            }
            /** The ECU mute on a live line: true when [recoverMute] brought it back and the poll goes on. */
            suspend fun muteEnds(): Boolean {
                if (recoveredAtCycle == cycle) {
                    SsmTrace.log("ECU mute again with no poll answered since it came back: reconnecting")
                    return false
                }
                val engine = engineRanBefore(silentForMs(transport))
                if (recoverMute(client, init.romId, addrs.first()) { lineHeldLow = true }) {
                    if (engine) muteReal = true
                    restartCounted = false
                    // the ECU's own silence: the restart pause learnt from it stays
                    restartPause.kept(init.romId)
                    recoveredAtCycle = cycle
                    // plain requests went mute on an ECU whose stream has given far more: the stream again
                    if (StreamPlan.streamAgain(fast, fastOffByRestarts, Repo.settings.streamOn, modeScore.preferStream(init.romId))) {
                        fast = true; fastOffByRestarts = false; fastFrameSeen = false; silentInRow = 0
                        SsmTrace.log("fast poll: plain requests went mute, ${modeScore.describe(init.romId)}: the stream again")
                    }
                    return true
                }
                if (restartCounted) {
                    restartCounted = false
                    streamRestarts.forget(init.romId)
                    // nor its step of the restart pause (kept, three key-offs made it 2 s for good)
                    restartPause.forget(init.romId)
                    SsmTrace.log("fast poll: that silent restart is not counted, the ECU did not come back")
                }
                return false
            }
            try { while (scope.isActive && failures < 5 && !Repo.settings.demo && capsSeen == Repo.capsVersion.value &&
                SensorBoxLink.ecuLease?.permitted != false && !letGo()) {
                syncListenOnly(transport)
                if (transport.passive) {
                    // the other tester's request has stopped the stream already
                    if (client.streaming) client.stopStream()
                    passiveRound(transport, addrs, skip, afSensor)
                    continue
                }
                if (wasPassive) {
                    wasPassive = false
                    SsmTrace.log("the other tester went quiet: polling again")
                    Repo.linkMessage.value = "ROM ${init.romId} · ${client.transport.name}"
                }
                // «обе стороны» or the valve currents asked for (at the connection or since): what the ECU's bits leave
                // out is read once (AvcsProbe), between two rounds; a running stream is stopped for it
                val avcsWant = Repo.settings.avcsBoth to Repo.settings.avcsCurrent
                if (avcsWant != avcsAsked && !gentlePoll) {
                    avcsAsked = avcsWant
                    if (avcsWant.first || avcsWant.second) {
                        if (client.streaming) stopStream(client)
                        runCatching { probeAvcs(client, init, addrs.firstOrNull()) }.onFailure { SsmTrace.log("avcs probe: $it") }
                    }
                }
                if (fast && !Repo.settings.streamOn) { fast = false; stopStream(client) }
                // the Fast Poll switch on again while connected: the stream is tried now, whatever turned it off (until
                // 1.0-beta14 only the next connection did, and Enderold's 572 stayed on plain requests the whole drive
                // whichever way the switch went)
                val retryNow = Repo.fastPollRetry.value
                if (StreamExtras.retryNow(retrySeen, retryNow, fast, Repo.settings.streamOn, transport is kg.forester.sg.ssm.KLineTransport)) {
                    fastPollRetrySeen = retryNow; usbGuiltyRoms.clear(); streamBlame.clear(); earlyBlame.clear(); streamNever.clear(); streamMore.clear()
                    // the drive's count of silent restarts goes with the switch (see StreamRestarts.retries)
                    streamRestarts.off(init.romId)
                    fast = true; fastFrameSeen = false; streamExtras.listChanged()
                    SsmTrace.log("fast poll: switched on again, trying the stream")
                }
                retrySeen = retryNow
                val dynoNow = System.currentTimeMillis()
                val dynoShort = if (dynoFine && dynoPoll.wanted(Repo.dynoTab.value, Repo.live.value, dynoNow))
                    DynoPoll.shortList(addrs, dynoSkip, client.transport.maxReadAddrs, ecuWatch.proven(guard.fastRoles().all), wide = fast) else null
                // the round counts to its mode's rate when it reads the regular list: not a side job's reads (RomProbe),
                // the dyno's short list, or the plain wait for the codes' start-up look (see ModeScore.at)
                modeScore.at(init.romId, if (EcuLink.sideReads === client || EcuLink.streamHeld || dynoShort != null || codeWatch.holdsStream(kg.forester.sg.data.Mono.ms())) null
                    else fast, android.os.SystemClock.elapsedRealtime())
                // another job reading on this link (EcuLink.sideReads): plain requests meanwhile, the stream again after it
                // (a fragile ECU whose first look found codes: plain requests until the look again, see CodeWatch.found)
                if (fast && EcuLink.sideReads !== client && !EcuLink.streamHeld && !codeWatch.holdsStream(kg.forester.sg.data.Mono.ms())) {
                    // a pull goes on with the rest of the values as they were: a whole read every couple of seconds
                    // keeps them fresh for the alerts (the request itself stops the stream, the next round starts it)
                    if (dynoShort != null && dynoPoll.fullDue(dynoNow)) {
                        val read = fullAddrs
                        val whole = EcuLink.mutex.withLock { client.read(read) }
                        val now = System.currentTimeMillis()
                        if (whole == null) {
                            // refused with the ticked ones: without them from now on, as the plain requests do
                            if (read.size > addrs.size) fullAddrs = addrs else {
                                failures++
                                tracker.tick(now)
                                if (cableGone()) break
                                if (ecuMuteOnLine(transport) || (recoveredAtCycle != cycle && muteEarly(transport, init.romId))) { if (muteEnds()) { failures = 0; continue }; break }
                            }
                            continue
                        }
                        failures = 0
                        var snap = decodeEcu(read, whole, now, skip)
                        if (!afSensor) snap = snap.copy(lambda = null)
                        if (read.size > addrs.size) ecuWatch.take(read, whole)
                        dynoPoll.noteFull(snap, now)
                        onSnapshot(snap, now)
                        modeScore.sample()
                        cycle++
                        continue
                    }
                    if (client.streaming && (dynoShort != null) != fastShort) stopStream(client)
                    // the ticked parameters ride along in the stream, but each new list is read on its own first:
                    // an address this ECU doesn't know would silence the whole stream, not just them
                    if (dynoShort == null && ecuWatch.refresh()) {
                        startTries = 0 // another list: started anew
                        streamExtras.listChanged()
                        load.isNew = true
                        if (client.streaming) stopStream(client)
                    }
                    // ticked ones that didn't answer get another try now and then, and those left out of the stream a
                    // fresh read (a manual gearbox never stops the stream)
                    // (on a fragile ECU only once a minute: each restart risks its silence, see StreamPlan.watchApartDue)
                    if (dynoShort == null && client.streaming && StreamPlan.watchApartDue((!ecuWatch.answers || load.apart) &&
                            ecuWatch.addresses.isNotEmpty(), System.currentTimeMillis() - maxOf(load.readMs, 0L), fragileNow(), restartPauseMs(),
                            withTcu = Repo.settings.gearbox != "mt" && Repo.tcu.value != null))
                        stopStream(client)
                    if (dynoShort == null && client.streaming && startTries == 0 && StreamPlan.fullAgainDue(streamExtras.shortRun, System.currentTimeMillis() - load.startMs))
                        stopStream(client)
                    if (!client.streaming && startTries > 0 && (dynoShort != null) == fastShort) {
                        // the last start got no frame though the line carried it: the same again, the last tries shorter
                        if (!fastShort && StreamPlan.shortStart(startTries) && (load.watched || load.guard) && fastAddrs.size > StreamPlan.SHORT_STREAM) {
                            streamExtras.shorten()
                            load.droppedAtMs = android.os.SystemClock.elapsedRealtime()
                            val few = ecuWatch.provenFor(addrs, guard.streamRoles(), (StreamPlan.SHORT_STREAM - addrs.size).coerceAtLeast(0))
                            load.watched = false
                            load.guard = few.isNotEmpty()
                            load.sides = 0
                            load.more = 0
                            load.apart = true
                            fastAddrs = addrs + few
                            fullAddrs = fastAddrs
                        }
                        while (fastFrames.tryReceive().isSuccess) Unit
                        fastRun = 0
                        if (!startStream(client, init.romId, fastAddrs, !fastShort && !StreamPlan.shortStart(startTries), fastFrames)) {
                            fast = false
                            SsmTrace.log("fast poll: stream not started, plain requests")
                            continue
                        }
                        streamInitAtMs = android.os.SystemClock.elapsedRealtime()
                    }
                    if (!client.streaming) {
                        startTries = 0
                        streamExtras.freshStart()
                        load.startMs = System.currentTimeMillis()
                        fastShort = dynoShort != null
                        if (dynoShort != null) { fastAddrs = dynoShort; load.none() }
                        else {
                            fastAddrs = streamList(client, init.romId, addrs, fastAddrs, load, fragileNow())
                            fullAddrs = fastAddrs
                        }
                        // a fragile ECU: its codes while the stream is down anyway (before the first start, after the
                        // transmission's turn or a mute), never by stopping a running one (see StreamCare)
                        if (!fastShort && fragileNow()) checkCodes(streaming = false, fragile = true)
                        if (codeWatch.holdsStream(kg.forester.sg.data.Mono.ms())) {
                            SsmTrace.log("codes: the first look found some before the ECU's start-up checks were over, " +
                                "the stream after the look again in ${CodeWatch.FIRST_MS / 1000} s")
                            continue
                        }
                        // and its transmission turn when due: not right after the stream's first frame (see StreamPlan)
                        if (!fastShort && StreamPlan.tcuBeforeStart(kg.forester.sg.data.Mono.ms(), fastTcuMs,
                                streamRestarts.tcuGapMs(init.romId, Repo.settings.tcuEvery), fragileNow(), Repo.settings.gearbox == "mt", tcuCalm.atfGapMs())) {
                            val at = System.currentTimeMillis()
                            pollTcu(client, at)
                            fastTcuMs = kg.forester.sg.data.Mono.ms()
                            tcuCalm.read(fastTcuMs, Repo.tcu.value?.takeIf { it.timeMs == at })
                        }
                        // a restart: the pause this ROM has needed before its stream starts again (see RestartPause)
                        restarting = fastFrameSeen
                        // counted from the last answer on the line, the transmission's too: a stream that stopped by itself
                        // has been quiet for a while already, and the whole pause on top made each such stop a hole of 4 s
                        // (Z259PJUQ, 2026-12-25)
                        if (restarting) {
                            val quiet = (client.transport as? kg.forester.sg.ssm.KLineTransport)?.unitsSilentForMs() ?: 0L
                            StreamPlan.restLeft(restartPauseMs(), quiet).let { if (it > 0) delay(it) }
                        }
                        while (fastFrames.tryReceive().isSuccess) Unit
                        val read = fastAddrs
                        fastRun = 0
                        // refused (another tester took the line, a list too long): plain requests for this connection,
                        // or the wait below would go round forever with nothing coming
                        startedAtMs = System.currentTimeMillis()
                        if (!startStream(client, init.romId, read, !fastShort, fastFrames)) {
                            fast = false
                            SsmTrace.log("fast poll: stream not started, plain requests")
                            continue
                        }
                        streamInitAtMs = android.os.SystemClock.elapsedRealtime()
                    }
                    // as long as the bytes take (31 addresses: half a second for the first frame), in two waits: after a
                    // stall of the whole unit the first one is over at once, the reader needs a moment to hand over what came
                    val waitMs = StreamPlan.frameWaitMs(fastAddrs.size, fastRun, startTries, fastFrameSeen, lossyNow())
                    val raw = withTimeoutOrNull(waitMs - FRAME_LAST_WAIT_MS) { fastFrames.receive() } ?: withTimeoutOrNull(FRAME_LAST_WAIT_MS) { fastFrames.receive() }
                    val now = System.currentTimeMillis()
                    if (raw == null) {
                        // the cable was taken from us (its connection closed): nothing more will come
                        if (SensorBoxLink.ecuLease?.permitted == false) break
                        // stopped by another request in between (trouble codes, a write): start it again
                        if (!client.streaming) continue
                        // a lost start: asked before the stop, whose own echo would count
                        val again = fastRun == 0 && !UnitPower.state.keyOff(silentForMs(transport)) &&
                            StreamPlan.startAgain(startTries, lossyNow(), (transport as? kg.forester.sg.ssm.KLineTransport)?.carriedLately() == true)
                        if (again) pacedStart.end(answered = false)
                        stopStream(client)
                        streamInitAtMs = 0L
                        if (again) { startTries++; continue }
                        startTries = 0
                        // it ran and stopped by itself, nothing asked of the ECU: started again at once, whatever it was shows then
                        if (fastRun >= 3) {
                            SsmTrace.log("fast poll: the stream went quiet by itself after $fastRun frames, " +
                                "nothing asked of the ECU, silent for ${silentForMs(transport)} ms", keep = true)
                            tracker.tick(now)
                            if (cableGone()) break
                            continue
                        }
                        // not a frame with the ticked parameters in it: the request may be too long for this ECU. The
                        // regular list streams on without them, neither the ECU's mute nor an ECU that doesn't stream
                        // (nor from an ECU that loses requests: it has had its tries, the last ones without them)
                        if (!fastShort && !lossyNow() && load.silent(fastRun)) {
                            if (load.watched) load.droppedAtMs = android.os.SystemClock.elapsedRealtime()
                            logLeftOut(load, fastAddrs.size, addrs.size)
                            continue
                        }
                        if (streamExtras.takeCleared()) SsmTrace.log("fast poll: the regular list was silent too, so it wasn't the watched " +
                            "addresses: they go back in the stream, the silence is the ECU's")
                        // no answers, or one or two as to a plain request: this ECU doesn't stream. One that has streamed
                        // in this connection does: its silence now is the ECU's, not the stream's (an alps unit lost
                        // the stream for the connection this way, the ECU mute a moment)
                        if (fastRun < 3 && !fastFrameSeen) {
                            fast = false
                            // one that has streamed far better than it answers plain requests: a mute at the start, the
                            // stream is tried again (see StreamPlan.retryNoStream), not off for the drive
                            noStreamAtMs = android.os.SystemClock.elapsedRealtime()
                            if (fastRun == 0 && modeScore.preferStream(init.romId) != true) { streamNever.silent(init.romId); streamMore.forget(init.romId) }
                            SsmTrace.log("fast poll: no stream from this ECU ($fastRun answers), plain requests")
                        } else {
                            // silent right after a restart (the transmission read in between): see StreamRestarts
                            val ignored = (transport as? kg.forester.sg.ssm.KLineTransport)?.ignoredRequests ?: 0
                            // counted only with the engine running up to it and no ACC off from the unit: the key turned
                            // off looks the same, and two of those in a drive turned the stream off for the next one
                            val silentMs = silentForMs(transport)
                            val n = if (engineRanBefore(silentMs) && !UnitPower.state.keyOff(silentMs))
                                streamRestarts.silent(init.romId, fastRun, fastFrameSeen, ignored) else 0
                            if (n > 0) restartCounted = true
                            silentInRow++
                            // the next restart of this ROM waits longer (its pause is learnt over drives); not one that loses
                            // requests, no pause helps it
                            val pause = if (n > 0 && restarting && !lossyNow()) restartPause.silent(init.romId) else -1L
                            val prefer = modeScore.preferStream(init.romId)
                            val verdict = StreamPlan.afterSilent(n, prefer, silentInRow)
                            if (verdict == StreamPlan.AfterSilent.OFF) { fast = false; fastOffByRestarts = true }
                            logAfterSilent(init.romId, verdict, prefer, pause) {
                                StreamCare.tcuGapMs(streamRestarts.tcuGapMs(init.romId, Repo.settings.tcuEvery), fragileNow(), restartPauseMs())
                            }
                            failures++
                            tracker.tick(now)
                            if (cableGone()) break
                            if (ecuMuteOnLine(transport) || (recoveredAtCycle != cycle && muteEarly(transport, init.romId))) { if (muteEnds()) { failures = 0; continue }; break }
                        }
                        continue
                    }
                    failures = 0
                    if (++fastRun == 1) {
                        pacedStart.end(answered = true)
                        if (startTries > 0) {
                            SsmTrace.log("fast poll: the ECU let $startTries of the stream's starts pass, frames on the next (${fastAddrs.size} addresses)")
                            client.onAnswered(startTries)
                            startTries = 0
                            streamExtras.shortUp()
                            // the transmission's turn counts from the stream's start as if the first one had been heard
                            if (fastTcuMs > 0) fastTcuMs += (now - startedAtMs).coerceIn(0L, 10_000L)
                        }
                        streamRestarts.streamed(init.romId); streamNever.streamed(init.romId)
                        silentInRow = 0
                        restartPause.kept(init.romId)
                        if (restarting && restartPause.framed(init.romId))
                            SsmTrace.log("fast poll: restarts after a ${restartPause.pauseMs(init.romId)} ms pause give frames on ROM ${init.romId}")
                        if (restarting) restartPause.relax(init.romId)?.let { SsmTrace.log("fast poll: the restarts hold on ROM ${init.romId}, a $it ms pause tried") }
                    }
                    if (!fastShort) load.framed()
                    if (!fastShort && load.watched && fastRun == 1) streamedWatch += watchKey(init.romId, ecuWatch.addresses)
                    streamInitAtMs = 0L
                    if (!fastFrameSeen) { fastFrameSeen = true; SsmTrace.log("fast poll: ${fastAddrs.size} addresses") }
                    var snap = decodeEcu(fastAddrs, raw, now, skip)
                    if (!afSensor) snap = snap.copy(lambda = null)
                    if (fastShort) {
                        val fresh = dynoFresh(fastAddrs, raw, snap)
                        snap = dynoPoll.full?.let { DynoPoll.merge(it, snap) } ?: snap
                        onSnapshot(snap, now, merged = true, fresh = fresh)
                    } else {
                        ecuWatch.take(fastAddrs, raw)
                        load.frame = Triple(fastAddrs, raw, now)
                        dynoPoll.noteFull(snap, now)
                        onSnapshot(snap, now)
                    }
                    modeScore.sample()
                    cycle++
                    val tick = kg.forester.sg.data.Mono.ms()
                    tcuCalm.sample(snap.rpm, snap.speedKmh, tick, snap.mapKpa)
                    // the transmission in between; its request stops the stream, the next round starts it again. The gap
                    // counts from the end of the last one, so the stream always runs [fastTcuGapMs] in between (a minute
                    // on a fragile ECU, see StreamCare)
                    val fragile = fragileNow()
                    if (!fastShort && StreamPlan.tcuInStream(tick, fastTcuMs, streamRestarts.tcuGapMs(init.romId, Repo.settings.tcuEvery),
                            fragile, Repo.settings.gearbox == "mt", restartPauseMs(), Repo.graphsShown.value,
                            calm = StreamPlan.tcuCanWait(tcuWanted() || gearWanted(), Repo.tcu.value?.atfC, Repo.tcu.value?.atfLamp == true, snap.speedKmh, tcuCalm.climbing()),
                            atfGapMs = tcuCalm.atfGapMs()) &&
                        tcuCalm.due(tick, tick - fastTcuMs, tcuWanted(), Repo.tcu.value, snap, gearWanted())) {
                        pollTcu(client, now)
                        fastTcuMs = kg.forester.sg.data.Mono.ms()
                        tcuCalm.read(fastTcuMs, Repo.tcu.value?.takeIf { it.timeMs == now })
                    }
                    if (!fastShort) codesBesideStream(client, load, fragile, moving = (snap.speedKmh ?: 0) > 0)
                    continue
                }
                if (noStreamAtMs >= 0 && Repo.settings.streamOn && !cableQuiet &&
                    StreamPlan.retryNoStream(modeScore.preferStream(init.romId), android.os.SystemClock.elapsedRealtime() - noStreamAtMs)) {
                    noStreamAtMs = -1L
                    fast = true; fastFrameSeen = false; silentInRow = 0
                    SsmTrace.log("fast poll: ${modeScore.describe(init.romId)}: the stream tried again")
                    continue
                }
                if (dynoShort != null && !dynoPoll.fullDue(dynoNow)) {
                    val short = EcuLink.mutex.withLock { client.read(dynoShort) }
                    val now = System.currentTimeMillis()
                    if (short != null) {
                        failures = 0
                        val snap = decodeEcu(dynoShort, short, now, skip).let { if (afSensor) it else it.copy(lambda = null) }
                        val fresh = dynoFresh(dynoShort, short, snap)
                        onSnapshot(dynoPoll.full?.let { DynoPoll.merge(it, snap) } ?: snap, now, merged = true, fresh = fresh)
                        modeScore.sample()
                        cycle++
                        continue
                    }
                    if (transport.passive) continue
                    // this ECU won't take the short list: the whole one, for this connection
                    dynoFine = false
                }
                // the ticked parameters that answered on their own ride in the same request, as in the stream: read
                // apart, they were a request later than the regular values (load_grev and P200 differed in the log)
                ecuWatch.refresh()
                // the misfire counters (EngineGuard.slowRoles): in this round only when their second is up (SlowRound); requests
                // in turns have a pace for each value (SlowPoll)
                val later = if (turns) emptySet() else slowRound.later(ecuWatch.onlyOf(guard.slowRoles()), kg.forester.sg.data.Mono.ms())
                val extra = if (joinWatch && ecuWatch.answers) ecuWatch.addresses.filter { it !in addrs && it !in later }.toIntArray() else IntArray(0)
                var read = addrs + extra
                if (turns) {
                    slowPoll.wants = guard.pollWants(kline = !slow, ecuWatch.params, ecuWatch.ticked)
                    slowPoll.round = SlowPoll.roundFor(client.ecuReadLimit, gentlePoll)
                }
                var round = readPlain(client, read, if (turns) slowPoll else null)
                // (not once the two have been answered together: an ECU that lets some requests pass, the A41009, would
                // have its watched values read apart for good after two lost answers)
                if (round == null && extra.isNotEmpty() && !(turns && joinedList === ecuWatch.addresses) && !transport.passive) {
                    read = addrs
                    round = readPlain(client, read, if (turns) slowPoll else null)
                    // refused together only when the regular ones then answer on their own, twice running: one lost
                    // answer, or the ECU going mute, read the ticked ones apart for good on a Legacy BP and an alps unit
                    if (round != null && ++joinRefused >= 2) {
                        joinWatch = false
                        SsmTrace.log("watched addresses refused together with the regular ones: read apart")
                    }
                } else if (round != null && extra.isNotEmpty()) {
                    joinRefused = 0
                    if (round.ages == null) joinedList = ecuWatch.addresses
                }
                val now = System.currentTimeMillis()
                if (round == null && transport.passive) continue
                if (round == null) {
                    slowRound.lost()
                    failures++
                    tracker.tick(now)
                    if (cableGone()) break
                    if (ecuMuteOnLine(transport) || (recoveredAtCycle != cycle && muteEarly(transport, init.romId))) { if (muteEnds()) { failures = 0; continue }; break }
                    continue
                }
                failures = 0
                val raw = round.raw
                if (!slowTold && round.ages != null) {
                    slowTold = true
                    val every = read.distinct().count { slowPoll.everyRound(it) }
                    SsmTrace.log((if (slow) "one address per request: " else "plain requests in turns: ") + "$every addresses every round" +
                        ", the other ${read.distinct().size - every} by their age, ${round.asked.size - every} now (all of them every ${slowPoll.rounds(read)} rounds)")
                }
                var snap = decodeEcu(read, raw, now, skip, round)
                // SSM answers any address; an A/F byte from an ECU without the wideband sensor would fake
                // "enrichment" in the fuel calculation
                if (!afSensor) snap = snap.copy(lambda = null)
                if (read.size > addrs.size) ecuWatch.take(read, raw, round.asked, round.got)
                // refused together: a request of their own about once a second, not one for every short round
                else if (!turns || joinWatch || android.os.SystemClock.elapsedRealtime() - apartAtMs >= WATCH_APART_MS) {
                    apartAtMs = android.os.SystemClock.elapsedRealtime()
                    ecuWatch.pollAlongside(client, read, raw, later, round.asked, round.got)
                }
                // the round that asked the slow ones has them: in the joined request, or read apart just now
                if (read.size > addrs.size || ecuWatch.answers) slowRound.answered() else slowRound.lost()
                dynoPoll.noteFull(snap, now)
                onSnapshot(snap, now)
                modeScore.sample(slowPoll.share(read, round.asked))
                // not in a pull: its turn would cost the short list one more request
                // a short round (see SlowPoll) is not a whole one: the transmission about as often as before
                val tcuEvery = Repo.settings.tcuEvery.coerceAtLeast(1) * (if (turns) slowPoll.shortRounds(read) else 1) * (if (gentlePoll) 4 else 1)
                if (++cycle % tcuEvery == 0 && dynoShort == null && Repo.settings.gearbox != "mt") pollTcu(client, now)
                if (dynoShort == null && (!gentlePoll || codeWatch.askedNow)) checkCodes()
            } } finally {
                // the ECU would go on sending to nobody; whoever comes next starts from a quiet line (a cable taken
                // from us has no line left to quiet)
                if (client.streaming && SensorBoxLink.ecuLease?.permitted != false) runCatching { client.stopStream() }
                // 0: never learnt, or proven wrong by a longer answer (SsmClient.proven)
                if (gentlePoll) Unit // its short requests are the mode's, not this ECU's limit
                else if (client.ecuReadLimit > 0) ecuReadLimits[init.romId] = client.ecuReadLimit else ecuReadLimits.remove(init.romId)
                // only a mute the ECU came back from (see muteReal): the ignition turned off gives the long gap too
                if (muteReal && (transport as? kg.forester.sg.ssm.KLineTransport)?.longGap == true) longGapRoms += init.romId
            }
            SsmTrace.polling = false
            if (callPaused || kg.forester.sg.ecuflash.EcuFlash.busy) {
                Repo.link.value = LinkState.NO_ECU
                closeLogs()
                return
            }
            if (capsSeen != Repo.capsVersion.value) {
                SsmTrace.log("capability bits changed: connecting again")
                continue
            }
            if (SensorBoxLink.ecuLease?.permitted == false) {
                SsmTrace.log("the USB device went to the wideband: polling stopped")
                closeLogs()
                continue
            }
            SsmTrace.keepPollTail(12)
            SsmTrace.log("ECU silent, polling stopped")
            val keyOff = UnitPower.state.keyOff(silentForMs(transport))
            // a fault, not a key-off: the engine ran up to the last sample, and the link is still down half a minute later
            if (!keyOff && faultWatch.looksLikeFault()) {
                val since = System.currentTimeMillis()
                scope.launch {
                    delay(30_000)
                    if (faultWatch.confirm(Repo.link.value == LinkState.CONNECTED, System.currentTimeMillis() - since)) LogUpload.auto(this@EcuService, "ECU silent")
                }
            }
            Repo.link.value = LinkState.NO_ECU
            Repo.linkMessage.value = if (keyOff) "Зажигание выключено (по сигналу магнитолы): жду ЭБУ" else "Связь с ЭБУ потеряна"
            closeLogs()
            // our requests stopped coming back off the line: not the ECU, the cable (its power or its USB side). Reopened,
            // with no K-line held low and no long gap for this ROM (NTKFT86J, WX55SX7S)
            if (cableQuiet && !keyOff) {
                SsmTrace.log("K-line: our requests no longer come back (cable power or USB): reopening the cable")
                Repo.linkMessage.value = "Кабель перестал слышать линию: переподключаю…"
                return
            }
            // a mute on a live line has had its line held low in place already (recoverMute, once per mute: the hold that
            // followed here until 1.0-beta19 came on top of it); the silent rounds below go on without another
        }
    }

    /** An ECU silent from the start of the app: the line and the cable reset now and then (see [SilentStart]). */
    private val silentStart = SilentStart()

    /** The ECU link let go for a call on the head unit (see [callPause]). */
    private var callPaused = false

    /** No question to the ECU now: a call on the head unit, or its ROM is being read or written, by whatever adapter this link goes. */
    private fun letGo(): Boolean = callPause() || kg.forester.sg.ecuflash.EcuFlash.busy

    /**
     * A call on the head unit, as its own call state shows (NWD's bt_phone_status, CallGuard.unitCallOn): the ECU link
     * is let go for the call and comes back after it. Максим (Ruen16, NWD Allwinner K2401, CH340 cable, 2026-11-30):
     * since CarPulse came the other side of a call did not hear him with the ignition on, did with it off, also with
     * the voice assistant off, and the cable dropped off USB a few seconds into each call. With the ignition on the
     * cable talks to the ECU without a break; this tells whether that traffic is what silences the call's microphone.
     */
    private fun callPause(): Boolean {
        val on = CallGuard.unitCallOn(this)
        if (on != callPaused) {
            callPaused = on
            SsmTrace.log(if (on) "a call on the head unit: the ECU link let go for the call" else "the call is over: the ECU link again", keep = true)
        }
        return on
    }

    private var wasPassive = false
    private var wasShared = false

    /** What the ECU really sends for the values some early ECUs lack (MAF, throttle, injection), skipped or not. */
    private fun logFirstRead(addrs: IntArray, raw: ByteArray) {
        val probe = intArrayOf(EcuParams.MAF_H, EcuParams.MAF_L, EcuParams.THROTTLE, EcuParams.INJ_PW)
        SsmTrace.log("first read, raw: " + probe.joinToString(" ") { a ->
            val i = addrs.indexOf(a)
            "%02X=%s".format(a, if (i in raw.indices) "%02X".format(raw[i].toInt() and 0xFF) else "--")
        })
    }

    /**
     * The bus says something of its own that we can read: a Subaru's ids, or the driver's own channels. Another make's
     * frames under the same ids are other things, and while they were «listened to» its OBD-II was never asked.
     */
    private fun canOnlyPossible(): Boolean = Repo.settings.canListen && kg.forester.sg.ssm.CanBroadcast.fresh() && !otherKnown() &&
        (kg.forester.sg.ssm.CanBroadcast.known() || kg.forester.sg.data.CanChannels.values().isNotEmpty())

    /**
     * Only listening to CAN: no unit answers the diagnostics, the values come from what is broadcast. For [CAN_ONLY_MS],
     * then the diagnostics are asked again (that takes up to 1.5 s, and after each sample it was one in two seconds).
     */
    private suspend fun canOnlyRound() {
        val until = kg.forester.sg.data.Mono.ms() + CAN_ONLY_MS
        do {
            Repo.link.value = LinkState.CONNECTED
            Repo.linkMessage.value = "Слушаю CAN без диагностики: видно кадров ${kg.forester.sg.ssm.CanBroadcast.idsSeen}"
            val now = System.currentTimeMillis()
            onSnapshot(kg.forester.sg.ssm.CanBroadcast.snapshot(now), now, answered = false)
            delay(150)
        } while (scope.isActive && kg.forester.sg.data.Mono.ms() < until && !Repo.settings.demo && canOnlyPossible() &&
            SensorBoxLink.ecuLease?.permitted != false && !CallGuard.unitCallOn(this))
    }

    /**
     * «Тихий режим»: another tester (a laptop on a second cable) polls the ECU, so we keep quiet and take the values
     * it gets. Only what it asks for comes through; the rest stays empty until the line is ours again.
     */
    private suspend fun passiveRound(transport: kg.forester.sg.ssm.SsmTransport, addrs: IntArray, skip: Set<Int>, afSensor: Boolean = true) {
        // by the setting: the other device (a Blitz and the like) is always there, asking or not
        val shared = (transport as? kg.forester.sg.ssm.KLineTransport)?.listenOnly == true
        if (!wasPassive || shared != wasShared) {
            wasPassive = true
            wasShared = shared
            if (!shared) Repo.settings.testerHeard = true // its line is listened to for longer from now on
            Repo.link.value = LinkState.CONNECTED
            Repo.linkMessage.value = if (shared) "K-линия занята другим прибором: только слушаю, показываю то, что спрашивает он"
                else "Тихий режим: на K-линии второй диагност (ноутбук). Не мешаю ему, читаю то, что он спрашивает"
            SsmTrace.log(if (shared) "passive: listening only (another device on the line, by the setting)" else "passive: another tester polls the ECU")
        }
        val got = transport.sniffed(addrs, 1500)
        val now = System.currentTimeMillis()
        if (got != null) {
            var snap = decodeEcu(got.first, got.second, now, skip)
            if (!afSensor) snap = snap.copy(lambda = null)
            onSnapshot(snap, now)
        } else tracker.tick(now)
        delay(250)
    }

    /** The Link demo's gas system (ГБО), see [LpgDemo]; null outside the Link demo. */
    private var linkLpg: LpgDemo? = null
    private var linkLpgMs = 0L

    /**
     * The Link demo has no trip (it is no drive of this car), but with the gas system on its header mark and gas cards
     * show the switch going over as on a drive. Only [TripState.lpg] is set, from the made-up level: nothing is counted.
     */
    private fun linkDemoLpg(snap: EcuSnapshot, now: Long) {
        val cfg = LpgCfg.of(Repo.settings)
        val d = linkLpg ?: LpgDemo().also { linkLpg = it }
        val lh = if ((snap.rpm ?: 0) > 300) FuelCalc.litersPerHour(snap, Repo.settings.fuelK) else 0.0
        val dt = FuelCalc.sampleDt(linkLpgMs, now)
        linkLpgMs = now
        d.step(now, snap, lh * dt / 3600.0, cfg)
        val speed = (snap.speedKmh ?: 0).toDouble()
        Repo.trip.value = Repo.trip.value.copy(lpg = d.now(now, cfg, lh, speed, null, 10.0))
    }

    /** The Link demo ended: its gas goes with it (a drive's tracker sets its own again with the next sample). */
    private fun linkDemoLpgOff() {
        if (linkLpg == null) return
        linkLpg = null
        linkLpgMs = 0L
        Repo.trip.value = Repo.trip.value.copy(lpg = null)
    }

    /** The values on the screens are of now again, at once (going old is noticed by [linkLossWatch]). */
    private fun freshSample() {
        Repo.sampleAge.sample(kg.forester.sg.data.Mono.ms())
        Repo.stale.value = false
    }

    /** Everything a fresh sample feeds: live values, charts, battery, trip and fuel, knock, CSV log. */
    private var historyMs = 0L

    /**
     * The charts' last minute, every sample of the stream (64-144 ms apart): up to 1.0-beta27 one per 200 ms, and a knock
     * or a boost peak of one frame was in the log but not on the chart. What a chart draws it thins itself, keeping the
     * lowest and the highest (see ChartRing). Only the dyno's short frames, 30 a second, still come here every other one.
     */
    private fun addHistory(snap: EcuSnapshot) {
        val t = snap.timeMs
        if (historyMs != 0L && t - historyMs in 0 until HISTORY_STEP_MS) return
        historyMs = t
        Repo.history.add(snap)
    }

    /**
     * The ROM's own values read in a short frame ([read], [raw] in its order) go where the full read puts them.
     * What this frame ([short] as decoded) is fresh for: with the FBKC in it, the knock events too.
     */
    private fun dynoFresh(read: IntArray, raw: ByteArray, short: EcuSnapshot): Set<String> {
        val own = guard.fastRoles()
        val got = own.all.filter { ecuWatch.proven(listOf(it)).let { a -> a.isNotEmpty() && a.all { x -> x in read } } }
        ecuWatch.takeOnly(got, read, raw)
        return own.fresh(short, got)
    }

    /**
     * [merged]: a short frame of the dyno over the last full read, see [DynoPoll.route]; [fresh]: what it read itself
     * (see [DynoPoll.freshIds]). [answered]: false where the round goes on by itself, whether or not anything came (see
     * [RateMeter]).
     */
    private fun onSnapshot(raw0: EcuSnapshot, now: Long, merged: Boolean = false, fresh: Set<String> = emptySet(), answered: Boolean = true) {
        val route = DynoPoll.route(merged, "knock" in fresh)
        // what the CAN bus broadcasts fills what the diagnostics did not give
        val raw = if (Repo.settings.canListen && !kg.forester.sg.data.CarKind.other.value) kg.forester.sg.ssm.CanBroadcast.fill(raw0, now) else raw0
        // the own CAN channels heard on the same bus: read like the ticked parameters (a CANable session has them already)
        if (Repo.settings.canListen && !kg.forester.sg.data.CanEcu.active) Repo.rrValues.update { kg.forester.sg.data.CanChannels.withValues(it, now) }
        // (a merged frame repeats the last full read's standard values)
        if (!merged) guard.judgeRom(raw, kg.forester.sg.data.Mono.ms())
        val read = guard.withDirectMap(raw)
        val snap = read.saneMaf(kg.forester.sg.data.Scales.maf.top.value)
        if (snap !== read && !mafDropLogged) {
            mafDropLogged = true
            SsmTrace.log("MAF %.2f g/s at %s rpm is impossible, ignored".format(read.mafGs, read.rpm))
        }
        if (snap.ages != null) LogColumns.turnsSeen = true
        Repo.live.value = snap
        settleSlip(snap)
        freshSample()
        val tickMs = android.os.SystemClock.elapsedRealtime()
        sampleGaps.tick(tickMs)
        // a merged frame is mostly the last full read again, the Link demo is no car
        if (!merged && answered && !Repo.linkDemo.value) Repo.ecuRate.tick(tickMs)
        // a sample from the car: the ignition is on, an ACC off or a screen off from before it was not the key (see
        // UnitPower.ecuAnswered); not the Link demo's made-up drive
        if (!Repo.linkDemo.value) {
            UnitPower.state.ecuAnswered()
            FreezeNote.sampleAt = android.os.SystemClock.uptimeMillis()
            linkAwake.sample(tickMs)
        }
        addHistory(snap)
        if (route.rules) battery.process(snap, kg.forester.sg.data.Mono.ms())
        // the Link demo's made-up drive is no trip of this car (as the regular demo's isn't)
        if (!Repo.linkDemo.value) tracker.process(snap, Repo.gps.value) // first: a new trip clears the knock events
        else linkDemoLpg(snap, now) // its gas system (ГБО) switches as a drive's would, counted in memory only
        if (route.scales) kg.forester.sg.data.Scales.process(snap)
        // a merged frame's MAF and timing may be from the last full read (a short list without them): a load from them with
        // the fresh rpm would put a full-throttle knock down as part throttle
        if (route.knock) knock.process(if (!merged) snap else snap.copy(mafGs = snap.mafGs.takeIf { "maf" in fresh },
            timingDeg = snap.timingDeg.takeIf { "timing" in fresh }, lambda = snap.lambda.takeIf { "afr" in fresh }))
        extras(snap, now, route.rules, fresh)
        // a merged frame goes into the files already open with what it read itself (see LogColumns.pullCells); which files
        // there are is settled with the next full read
        if (merged) { for (l in listOfNotNull(logger, defogLogger, handLogger)) l.write(snap, Repo.gps.value, null, Repo.tcu.value, Repo.rrValues.value, fresh) }
        // the usual log by its switch, on a running engine; «Запись лога кнопкой обогрева»: a press of the rear
        // defogger starts a file of its own next to it, the release ends it (DefogLog: it no longer replaces the usual one)
        else {
            val running = logRun.running(snap.rpm, kg.forester.sg.data.Mono.ms()) && !Repo.linkDemo.value
            val want = DefogLog.files(Repo.settings.logByDefogger, Repo.settings.logEnabled)
            // the ticked parameters are extra columns: a new file when the choice changes
            // the other AVCS sides, when asked for, are logged like a ticked parameter: no column of their own otherwise
            // «Начать запись»: by the button alone, the engine stopped too
            val hand = HandLog.wanted(kg.forester.sg.data.Mono.ms()) && !Repo.linkDemo.value
            val extras = if (hand || running && (want.auto || want.defog))
                LogColumns.extras(Repo.rrPolled.value, guard.roleIds(), Repo.internalWatch.value - guard.avcsIds(), Repo.settings.watchIds)
            else null
            val settled = extras != null &&
                logSettle.settled(Triple(extras, LogColumns.enabled().map { it.key }, Repo.settings.logFullNames), kg.forester.sg.data.Mono.ms())
            logger = logFile(logger, running && want.auto, extras, settled, "") { Repo.logFile.value = it.file.name }
            defogLogger = logFile(defogLogger, running && want.defog, extras, settled, DefogLog.FILE_SUFFIX) { Repo.defogLogFile.value = it.file.name }
            // the button's file, once closed, can be deleted at once (wip/uxfix review: it stayed «being written» until the next press)
            if (defogLogger == null && Repo.defogLogFile.value != null) Repo.defogLogFile.value = null
            handLogger = logFile(handLogger, hand, extras, settled, HandLog.FILE_SUFFIX) { HandLog.file.value = it.file.name }
            if (handLogger == null && HandLog.file.value != null) HandLog.file.value = null
            val rr = kg.forester.sg.data.RrAge.fresh(Repo.rrValues.value)
            logger?.write(snap, Repo.gps.value, Repo.trip.value.lhNow, Repo.tcu.value, rr)
            defogLogger?.write(snap, Repo.gps.value, Repo.trip.value.lhNow, Repo.tcu.value, rr)
            handLogger?.write(snap, Repo.gps.value, Repo.trip.value.lhNow, Repo.tcu.value, rr)
        }
        updateNotification()
    }

    /**
     * The car is what its ECU says, nothing to set by hand: another ROM than last time is another car (fresh
     * boost, MAF and load scales), and the 3D car on the home screen follows it unless the driver chose one.
     */
    /**
     * A connection with no SSM2 ROM to tell the engine by (OBD-II, SSM1): the last SSM car's cylinders, diesel and
     * name for the gear tables go back to the defaults (the review: an EE20's diesel count, or an H6's six cylinders,
     * stayed on the next car read over OBD-II). OBD-II's own fuel type (PID 51) still says diesel (Fuel.current).
     */
    private fun carNotFromRom(cylinders: Int = 4) {
        FuelCalc.cylinders = cylinders
        kg.forester.sg.ssm.Fuel.diesel = false
        Gears.car = null
    }

    private fun carFromEcu(romId: String) {
        val s = Repo.settings
        if (s.lastRomId.isNotEmpty() && s.lastRomId != romId) {
            // another car: its own scales, IAM, usual boost and idle history
            kg.forester.sg.data.Scales.reset()
            RulesHost.forgetCar(this)
            guard.reset()
        }
        s.lastRomId = romId
        // the stream off once on a car whose lamps have lit with it (see LampCare), before this connection starts one
        if (s.lampCare(romId)) SsmTrace.log("fast poll: off on ROM $romId, the ABS and DCCD lamps lit with it there", keep = true)
        val known = kg.forester.sg.ssm.EcuIds.car(this, romId)
        // the gear guess picks its gearbox table by the car, the fuel count without a MAF its cylinders by the engine
        Gears.car = known
        if (s.gearbox != "mt" && Gears.manualByRom(known) == true) SsmTrace.log("gearbox setting «${s.gearbox}», the ROM is a manual's ($known): the rules take a manual")
        val engine = known?.let { kg.forester.sg.ssm.EngineId.fromCar(it) } ?: kg.forester.sg.ssm.EngineId.fromRomId(romId)
        FuelCalc.cylinders = engine?.cylinders ?: 4
        kg.forester.sg.ssm.Fuel.diesel = engine?.diesel == true
        // a sports ECU has no ROM to tell the car by, and says nothing against the model it has
        if (romId != "LINK") kg.forester.sg.ui.car3dFromEcu(s.car3d, s.car3dCustom, known).let { if (it != s.car3d) s.car3d = it }
        if (known == null) return
        Repo.carVersion.value++
    }

    /**
     * The head unit still on long after the ignition went off (the ECU silent after a drive, the screen awake):
     * an ACC wire on constant 12 V or a unit that never sleeps empties the battery overnight. Said at 10 and 60 min.
     */
    private suspend fun headUnitWatch() {
        var ranMs = 0L
        var silentSince = 0L
        var said = 0
        val pm = getSystemService(android.os.PowerManager::class.java)
        var lastTick = android.os.SystemClock.elapsedRealtime()
        while (scope.isActive) {
            delay(30_000)
            // awake time only: a unit that went to sleep after the drive did right, and the hours it slept are no
            // «on without the ECU» (1.0-beta4 said «842 min» on waking up from a night's sleep)
            val now = android.os.SystemClock.uptimeMillis()
            val tick = android.os.SystemClock.elapsedRealtime()
            val slept = tick - lastTick > 5 * 60_000L
            lastTick = tick
            if (slept) { ranMs = 0L; silentSince = 0L; said = 0; continue }
            if (Repo.settings.demo) { ranMs = 0L; silentSince = 0L; said = 0; continue } // the demo's engine is no drive
            if (Repo.link.value == LinkState.CONNECTED) {
                if ((Repo.live.value.rpm ?: 0) > 400) ranMs = now
                silentSince = 0L; said = 0
                continue
            }
            if (ranMs == 0L || Repo.settings.demo || !Repo.settings.feature("battAlert")) continue
            if (silentSince == 0L) silentSince = now
            val off = (now - silentSince) / 60_000L
            if (pm?.isInteractive != true) continue
            if ((said == 0 && off >= 10) || (said == 1 && off >= 60)) {
                said++
                Alerts.raise("headUnitOn", "Связи с ЭБУ нет уже $off мин, а магнитола работает. Если зажигание выключено, она разряжает аккумулятор: " +
                    "за ночь он может сесть так, что машина не заведётся. Проверьте, что провод ACC отключается вместе с ключом", Alerts.Level.WARN, 30 * 60_000L)
            }
        }
    }

    /** Engine guard, G-meter, acceleration timer: everything that only reads the samples. */
    private fun extras(snap: EcuSnapshot, now: Long, rules: Boolean = true, fresh: Set<String> = emptySet()) {
        faultWatch.sample(snap.rpm, now)
        LampLog.state.sample(snap.rpm)
        if ((snap.rpm ?: 0) > 0) engineSeenMs = kg.forester.sg.data.Mono.ms()
        // «Открывать приложение при пуске двигателя»: a real engine only, the demos' made-up rpm opens nothing
        if (!Repo.settings.demo && !Repo.linkDemo.value) WakeWatch.engineSample(this, snap.rpm, snap.speedKmh)
        runCatching { guard.process(snap, Repo.tcu.value, now, rules, kg.forester.sg.data.Mono.ms(), fresh) }.onFailure { SsmTrace.log("guard: $it") }
        val s = Repo.settings
        if (s.feature("motion")) runCatching { Motion.process(snap, Repo.gps.value, now) }
        if (s.feature("perf")) runCatching { Perf.process(snap, Repo.gps.value, now) }.onFailure { SsmTrace.log("perf: $it") }
    }

    /**
     * A CANable on the dash CAN of a sports ECU (Link G4X…): nothing is asked, the ECU streams by itself. The Link's
     * Dash2Pro or Generic Dash is found on its own; anything else is read with the driver's own CAN channels.
     */
    private suspend fun canableSession(port: UsbSerialPort) {
        // «Подобрать скорость» (the CAN wizard): listen-only at each speed before the session opens the bus
        if (kg.forester.sg.ssm.CanBaudProbe.requested) {
            Repo.link.value = LinkState.CONNECTING
            Repo.linkMessage.value = "CANable: подбираю скорость шины (только приём)"
            kg.forester.sg.ssm.CanBaudProbe.runOn(port) { Repo.settings.canKbit = it }
        }
        val kbit = Repo.settings.canKbit
        // normal mode on a sports ECU's dash CAN (it may be the only node to ACK the stream), listen-only on the car's bus
        val listenOnly = kg.forester.sg.data.CanConfig.slcanListenOnly()
        val bus = kg.forester.sg.ssm.SlcanPort(port)
        if (!bus.open(kbit, listenOnly)) {
            Repo.link.value = LinkState.NO_ECU
            Repo.linkMessage.value = "CANable не включил режим «только приём»: шина машины не открыта. Обновите прошивку slcan или выключите этот режим в мастере CAN"
            SsmTrace.log("CANable: listen-only refused")
            delay(5000)
            return
        }
        SsmTrace.log("CANable: bus open at $kbit kbit/s" + if (listenOnly) ", listen-only" else "")
        canSession(bus, kbit) {
            Repo.settings.canKbit == kbit && kg.forester.sg.data.CanConfig.slcanListenOnly() == listenOnly && !kg.forester.sg.ssm.CanBaudProbe.requested
        }
    }

    /**
     * The CAN adapter on a USB serial chip (an Arduino or ESP32 with RealDash CAN, an ESP32RET, an slcan clone): its
     * protocol picked, remembered or asked for, then the same session as the CANable's.
     */
    private suspend fun canUsbSession(port: UsbSerialPort, driver: UsbSerialDriver, id: String) {
        val sig = kg.forester.sg.data.CanConfig.signature()
        Repo.link.value = LinkState.CONNECTING
        Repo.linkMessage.value = "USB $id: узнаю протокол CAN-адаптера…"
        val serial = UsbDeviceRegistry.serial(driver.device)?.takeIf { it.isNotBlank() }?.let { "/$it" }.orEmpty()
        // an slcan adapter may find the speed first (the CAN wizard's probe): the one it opened at is in the settings then
        val bus = CanLinks.openUsb(port, driver.device.deviceName, id + serial, Repo.settings.canKbit)
        val kbit = Repo.settings.canKbit
        if (bus == null) {
            Repo.link.value = LinkState.ERROR
            Repo.linkMessage.value = if (CanLinks.lastNote.isNotEmpty()) "USB $id → ${CanLinks.lastNote}"
                else "USB $id не ответил как CAN-адаптер (RealDash CAN, GVRET, slcan). RealDash-адаптер молчит, " +
                    "пока на шине нет кадров: включите зажигание или выберите протокол вручную"
            delay(2000)
            return
        }
        Repo.adapterFound.value = "USB $id → ${CanLinks.lastNote}"
        SsmTrace.log("CAN ${bus.title} on USB $id at $kbit kbit/s")
        canSession(bus, kbit) {
            Repo.settings.canKbit == kbit && kg.forester.sg.data.CanConfig.signature() == sig && !kg.forester.sg.ssm.CanBaudProbe.requested
        }
    }

    /** The CAN adapter on Bluetooth (SPP or BLE UART) or Wi-Fi (TCP, GVRET's port 23 by default, found by mDNS). */
    private suspend fun canRemoteSession() {
        val cfg = kg.forester.sg.data.CanConfig
        val sig = cfg.signature()
        Repo.link.value = LinkState.CONNECTING
        val link = if (cfg.transport == "bt") {
            if (cfg.btAddress.isEmpty()) {
                Repo.link.value = LinkState.NO_CABLE
                Repo.linkMessage.value = "Выберите Bluetooth CAN-адаптер: Настройки → «Машина и адаптер»"
                return
            }
            if (!btAllowed()) {
                Repo.link.value = LinkState.NO_PERMISSION
                Repo.linkMessage.value = "Нет разрешения на Bluetooth (Настройки → «Машина и адаптер»)"
                return
            }
            Repo.linkMessage.value = "Подключение к ${cfg.btName.ifEmpty { cfg.btAddress }}…"
            CanLinks.bluetooth(this, cfg.btAddress) { btSocket(cfg.btAddress, cfg.btName, quiet = true)?.second }
        } else {
            val target = CanLinks.hostPort(cfg.tcpHost)
                ?: CanLinks.discover(this, 3000).firstOrNull()?.let { CanLinks.hostPort(it.second) }
                ?: CanLinks.hostPort(CanLinks.DEFAULT_TCP)!!
            Repo.linkMessage.value = "Подключение к CAN-адаптеру ${target.first}:${target.second}…"
            CanLinks.tcp(this, target.first, target.second)
        }
        if (link == null) {
            Repo.link.value = LinkState.NO_CABLE
            Repo.linkMessage.value = if (cfg.transport == "bt") "Bluetooth CAN-адаптер не отвечает (включено питание? не занят другим приложением?)"
                else "Wi-Fi CAN-адаптер не отвечает: магнитола в его сети? Адрес в настройках верный?"
            return
        }
        try {
            val order = if (cfg.transport == "tcp") listOf("gvret", "realdash", "slcan") else listOf("realdash", "gvret", "slcan")
            val bus = CanLinks.openRemote(link, Repo.settings.canKbit, order)
            // the speed the adapter was opened at (an slcan one may have found it by the wizard's probe)
            val kbit = Repo.settings.canKbit
            if (bus == null) {
                Repo.link.value = LinkState.ERROR
                Repo.linkMessage.value = if (CanLinks.lastNote.startsWith("slcan:")) "${link.label} → ${CanLinks.lastNote}"
                    else "${link.label}: не похоже на CAN-адаптер (RealDash CAN, GVRET, slcan). " +
                        "RealDash-адаптер молчит, пока на шине нет кадров: включите зажигание или выберите протокол вручную"
                return
            }
            Repo.adapterFound.value = "${link.label} → ${bus.title} (${CanLinks.lastNote})"
            SsmTrace.log("CAN ${bus.title} on ${link.label} at $kbit kbit/s")
            canSession(bus, kbit) {
                Repo.settings.adapter == "canable" && Repo.settings.canKbit == kbit && cfg.signature() == sig && !kg.forester.sg.ssm.CanBaudProbe.requested
            }
        } finally {
            runCatching { link.close() }
        }
    }

    /**
     * The SensorBox's own CAN (an ESP32-S3 with a transceiver) in place of a CANable: the same session, the frames
     * come through [SensorBoxLink]'s connection to the box. Its speed and mode are the box's settings («Датчики и экраны», CAN-шина).
     */
    private suspend fun boxCanSession() {
        val kbit = kg.forester.sg.data.BoxCan.cfg.value.kbit
        SsmTrace.log("SensorBox CAN: session at $kbit kbit/s")
        // the box takes the speed it is set to: the wizard's speed probe is for slcan adapters
        kg.forester.sg.ssm.CanBaudProbe.unsupported("SensorBox")
        kg.forester.sg.data.BoxCanBus.Source().use { bus ->
            canSession(bus, kbit) {
                Repo.settings.adapter == "canable" && kg.forester.sg.data.BoxCanBus.available() && kg.forester.sg.data.BoxCan.cfg.value.kbit == kbit &&
                    !kg.forester.sg.ssm.CanBaudProbe.requested
            }
        }
    }

    /**
     * The frames of [bus] (a CANable, a RealDash CAN or GVRET device, the SensorBox or the Link demo) through the Link's
     * decoding, while [on]. The status line names the adapter by its [kg.forester.sg.ssm.CanSource.title].
     */
    private suspend fun canSession(bus: kg.forester.sg.ssm.CanSource, kbit: Int, on: () -> Boolean) {
        val link = kg.forester.sg.ssm.LinkDash
        link.reset()
        kg.forester.sg.ssm.CanMonitor.clear()
        kg.forester.sg.data.CanChannels.clearValues()
        kg.forester.sg.data.CanEcu.reset()
        kg.forester.sg.data.CanEcu.active = true
        // the Link car is a car of its own: switching to it (or back to the stock ECU) starts its scales, usual boost
        // and idle history afresh, as another ROM does
        runCatching { carFromEcu("LINK") }
        Repo.settings.carTurbo = kg.forester.sg.data.HomeLayout.carHasTurbo(false, false, true, Repo.settings.linkTurbo)
        // the untouched factory screen: the cards a Link fills, not the stock ECU's it leaves empty
        if (Repo.settings.homeTiles.isEmpty()) Repo.settings.homeTiles = kg.forester.sg.data.HomeLayout.linkDefault()
        ecuWatch.clear(); tcuWatch.clear(); handBits.clear()
        Repo.obdMode.value = false
        Repo.ecuInit.value = null; Repo.ecuInitRaw.value = null
        Repo.tcuStatus.value = "АКПП: нет (спортивный ЭБУ по CAN)"
        Repo.link.value = LinkState.CONNECTING
        val name = bus.title
        Repo.linkMessage.value = "$name: шина $kbit кбит открыта, жду кадры"
        // the one adapter the transmit gate may write to while this session runs
        kg.forester.sg.ssm.CanTx.attach(bus)
        var lastFrame = System.currentTimeMillis()
        // by the clock that never leaps: the unit's set back would stop the samples until it has caught up
        var lastSample = Long.MIN_VALUE / 2
        var linkLogged = false
        var limitsLogged = emptyList<String>()
        var replaying = false
        try {
            while (scope.isActive && !Repo.settings.demo && on() && SensorBoxLink.ecuLease?.permitted != false && !kg.forester.sg.ecuflash.EcuFlash.busy) {
                val frames = bus.read(100)
                val now = System.currentTimeMillis()
                for (f in frames) kg.forester.sg.ssm.CanBus.live(f, now, link = true)
                if (frames.isNotEmpty()) lastFrame = now
                val tick = kg.forester.sg.data.Mono.ms()
                if (tick - lastSample < 100) continue
                lastSample = tick
                // a log is played back: its values are for the sniffer, not a drive of this car (no alarms, no trip, no log)
                if (kg.forester.sg.ssm.CanReplay.active) {
                    if (!replaying) { replaying = true; clearLive() }
                    Repo.linkMessage.value = "$name: идёт воспроизведение записи CAN, данные машины не читаются"
                    tracker.tick(now)
                    continue
                }
                replaying = false
                // a sports ECU says how many by itself, in its stream: no request
                kg.forester.sg.data.CanEcu.values()["${kg.forester.sg.data.CanEcu.PREFIX}FAULTS"]?.toInt()?.let { n ->
                    if (Repo.checkEngine.value?.engine != n) Repo.checkEngine.value = CheckEngine(engine = n)
                }
                if (now - lastFrame > 3000) {
                    Repo.link.value = LinkState.NO_ECU
                    Repo.linkMessage.value = "$name на связи, но шина молчит. Зажигание включено? Скорость $kbit кбит та же, что в настройках CAN у ЭБУ?" +
                        if (bus.errors > 0) " Адаптер отвечает ошибкой (${bus.errors})" else ""
                    tracker.tick(now)
                    continue
                }
                val id = link.id
                if (id != null) kg.forester.sg.ssm.CanTx.ecuHeard()
                if (id != null && !linkLogged) { linkLogged = true; SsmTrace.log("Link ${link.format?.title} on CAN id %03X (%d)".format(id, id)) }
                link.limits(now).takeIf { it != limitsLogged }?.let { limitsLogged = it; if (it.isNotEmpty()) SsmTrace.log("Link limits: ${it.joinToString()}") }
                Repo.link.value = LinkState.CONNECTED
                Repo.linkMessage.value = if (id != null) "Link (${link.format?.title}, ID %d) · %s %d кбит".format(id, name, kbit)
                    else "$name: на шине ${kg.forester.sg.ssm.CanMonitor.idsSeen(now)} ID, поток Link (Dash2Pro или Generic Dash) не найден. Что идёт по CAN: Настройки, Машина и адаптер"
                Repo.rrAvailable.value = kg.forester.sg.data.CanEcu.params()
                Repo.rrPolled.value = Repo.rrAvailable.value
                Repo.rrValues.value = kg.forester.sg.data.CanEcu.values(now)
                Repo.pollAddresses.value = Repo.rrAvailable.value.size
                val heard = link.fresh(now)
                val snap = if (heard) link.snapshot(now) else EcuSnapshot(timeMs = now)
                onSnapshot(snap, now, answered = heard && now - lastFrame < 300)
            }
        } finally {
            kg.forester.sg.ssm.CanTx.detach(bus)
            kg.forester.sg.data.CanEcu.active = false
            bus.close()
            Repo.rrAvailable.value = emptyList(); Repo.rrPolled.value = emptyList(); Repo.rrValues.value = emptyMap()
            Repo.link.value = LinkState.NO_CABLE
        }
    }

    /** The unit on this connection answers OBD-II and has no value for the gauges in it (see [NoAnswerText]). */
    @Volatile private var obdBare = false

    /**
     * Standard OBD-II polling until the ECU goes silent. Returns false if the ECU did not answer at all. [first]: SSM was
     * not asked before it (see [elmSession]).
     */
    private suspend fun obdSession(link: ObdLink, first: Boolean = false): Boolean {
        val obd = Obd2(link)
        try {
            if (EcuLink.mutex.withLock { runCatching { obd.init() }.getOrDefault(false) } != true) return false
            obdBare = obd.polledCount == 0
            if (obdBare) {
                // not «connected» for five empty polls and then «silent»: it answers, with nothing for the gauges
                SsmTrace.log("OBD: the unit answers and lists no value the app shows", keep = true)
                Repo.link.value = LinkState.NO_ECU
                Repo.linkMessage.value = NoAnswerText.of(link.name, null, obdFailed = false, obdBare = true, noSsm = elmNow?.ignoresBypass == true)
                return true
            }
            EcuLink.obd = obd
            if (!first) elmNote?.ssmSilent()
            ecuWatch.clear(); tcuWatch.clear(); handBits.clear()
            // a new connection takes up what the last one learned, before anything watches obdMode (CarKind writes it once it
            // knows the car is another make)
            Repo.settings.updateOtherTurbo { it.connected() }
            Repo.obdMode.value = true
            carNotFromRom()
            Repo.ecuInit.value = null; Repo.ecuInitRaw.value = null
            Repo.tcuStatus.value = "АКПП: недоступна в режиме OBD-II"
            Repo.link.value = LinkState.CONNECTED
            val title = if (first || kg.forester.sg.data.CarKind.other.value) "OBD-II · ${link.name}: основные параметры"
                else "OBD-II · ${link.name}: основные параметры (SSM не ответил)"
            Repo.linkMessage.value = title
            // the VIN once: the make for the trouble codes and OBDb, the car for the header
            val vin = EcuLink.mutex.withLock { runCatching { obd.vin() }.getOrNull() }
            SsmTrace.log(if (vin != null) "VIN read ok, ${vin.length} bytes (OBD 09 02)" else "VIN read failed (OBD 09 02)")
            // a Subaru that has spoken SSM on this app before, caught by the K-line OBD try just as the ignition came on:
            // SSM gives it all, so back to it (one older than SSM2 has never answered it and stays here)
            if (link is kg.forester.sg.ssm.KLineObd && vin != null && Repo.settings.lastRomId.isNotEmpty() &&
                runCatching { kg.forester.sg.data.Brands.get(this).isSubaru(vin) }.getOrDefault(false)) {
                SsmTrace.log("K-line OBD: a Subaru that answers SSM, back to SSM")
                return true
            }
            if (vin != null) Repo.vin.value = vin
            // the unit's own name and calibration (mode 09), for Настройки → Система instead of the SSM ids
            val ecuIds = EcuLink.mutex.withLock { runCatching { obd.ecuIds() }.getOrNull() }
            SsmTrace.log("ECU (OBD 09 0A/04): ${ecuIds ?: "—"}")
            Repo.obdEcu.value = ecuIds.orEmpty()
            // PID 0B's scale as this car's last connection settled it (O-05): right from the start, the engine running or not
            val scaleKey = kg.forester.sg.ssm.ObdScaleMemo.key(vin, ecuIds)
            val otherCar = elmNote?.car(scaleKey) == true
            if (otherCar) (link as? ElmObd)?.otherCar()
            // the adapter sits in another car than last time, or in a Subaru: SSM gives it all, so it is asked after all
            if (first && (otherCar || (vin != null && runCatching { kg.forester.sg.data.Brands.get(this).isSubaru(vin) }.getOrDefault(false)))) {
                SsmTrace.log("OBD-II first: another car on this adapter, SSM is asked")
                return true
            }
            if (obd.mapScale.needsEvidence) obd.restoreMapScale(kg.forester.sg.ssm.ObdScaleMemo.get(Repo.settings.obdMapScales, scaleKey, obd.mapScale.maxKpa))
            var scaleKept = obd.mapScale.verdict
            var obdb = obdbPoller(vin)
            var obdbSeen = kg.forester.sg.ssm.Obdb.changed.value
            Repo.pollAddresses.value = obd.polledCount
            var failures = 0
            val silence = kg.forester.sg.ssm.ObdSilence()
            SsmTrace.polling = true
            Repo.checkEngine.value = null
            codeWatch.newConnection(kg.forester.sg.data.Mono.ms())
            while (scope.isActive && failures < 5 && !Repo.settings.demo && SensorBoxLink.ecuLease?.permitted != false && !kg.forester.sg.ecuflash.EcuFlash.busy) {
                val now = System.currentTimeMillis()
                val began = kg.forester.sg.data.Mono.ms()
                // a set downloaded or switched on while connected
                if (obdbSeen != kg.forester.sg.ssm.Obdb.changed.value) {
                    obdbSeen = kg.forester.sg.ssm.Obdb.changed.value
                    obdb = obdbPoller(vin ?: Repo.vin.value)
                }
                val ticked = Repo.settings.watchIds
                // and what the guard reads by itself (the oil's PID 5C), ticked or not
                obd.watched = ticked + Repo.internalWatch.value
                obdb?.watched = ticked + Repo.internalWatch.value
                val avail = obd.extraParams() + (obdb?.params ?: emptyList())
                if (Repo.rrAvailable.value != avail) Repo.rrAvailable.value = avail
                Repo.rrPolled.value = avail.filter { it.id in ticked }
                val polled = EcuLink.mutex.withLock { runCatching { obd.poll(now) } }
                // the adapter's link broke: nothing more comes through it, connected to again at once
                if (link.broken) polled.exceptionOrNull()?.let { throw it }
                val snap = polled.getOrNull()
                if (snap == null) {
                    failures++
                    if (silence.silent(kg.forester.sg.data.Mono.ms())) {
                        SsmTrace.log("OBD: the ECU is silent, values cleared")
                        obd.forget()
                        clearLive()
                        Repo.link.value = LinkState.NO_ECU
                        Repo.linkMessage.value = "ЭБУ не отвечает: зажигание выключено или адаптер отошёл"
                    }
                    tracker.tick(now)
                    continue
                }
                failures = 0
                if (silence.good(kg.forester.sg.data.Mono.ms())) {
                    SsmTrace.log("OBD: the ECU answers again")
                    Repo.link.value = LinkState.CONNECTED
                    Repo.linkMessage.value = title
                }
                // a scale the engine-off evidence settled is kept for the car's next connection
                val scale = obd.mapScale
                if (scaleKey != null && scale.needsEvidence && scale.maxKpa != null && scale.verdict != scaleKept &&
                    scale.verdict != kg.forester.sg.ssm.ObdMapScale.Verdict.UNKNOWN) {
                    scaleKept = scale.verdict
                    Repo.settings.obdMapScales = kg.forester.sg.ssm.ObdScaleMemo.put(Repo.settings.obdMapScales, scaleKey, scale.maxKpa, scale.verdict)
                }
                if (obdb != null) EcuLink.mutex.withLock { runCatching { obdb?.poll(link, now) }.onFailure { SsmTrace.log("OBDb: $it") } }
                Repo.rrValues.value = obd.extraValues() + (obdb?.values() ?: emptyMap())
                onSnapshot(snap, now)
                if (codeWatch.due(kg.forester.sg.data.Mono.ms())) {
                    // mode 01 PID 01: one request, the lamp and the stored codes' count
                    codeWatch.done(kg.forester.sg.data.Mono.ms())
                    EcuLink.mutex.withLock { runCatching { obd.readiness() }.getOrNull() }?.let {
                        Repo.checkEngine.value = CheckEngine(it.dtcCount, 0, it.mil)
                        CodeJournal.counted(it.dtcCount)
                    }
                }
                // a fast CAN adapter would go round 100 times a second: 10 a second is plenty
                delay(((if (link.isCan) 100L else 200L) - (kg.forester.sg.data.Mono.ms() - began)).coerceAtLeast(0))
            }
            Repo.link.value = LinkState.NO_ECU
            Repo.linkMessage.value = "Связь с ЭБУ потеряна"
            return true
        } finally {
            SsmTrace.polling = false
            EcuLink.obd = null
            Repo.obdMode.value = false
            Repo.rrAvailable.value = emptyList(); Repo.rrPolled.value = emptyList(); Repo.rrValues.value = emptyMap()
            closeLogs()
            runCatching { link.close() }
        }
    }

    /**
     * A pre-1999 engine unit over SSM1 (the old Select Monitor protocol: 1953 baud, one address streamed at a time) on
     * a USB serial cable wired to the OBD socket's pins 12 and 13. Its values fill the common snapshot where the unit
     * matches (rpm, speed, coolant, battery, timing, injection, mixture correction, wastegate), so the home screen, the
     * log and the trips work as on SSM2; every block of the unit is also a parameter on «Датчики».
     *
     * Returns false when nothing answered SSM1 (the caller makes the next connection an SSM2 one), true after a session.
     */
    private suspend fun ssm1Session(port: UsbSerialPort): Boolean {
        val client = kg.forester.sg.ssm.SsmP1Client(port)
        val base = kg.forester.sg.ssm.SsmP1Defs.base(this)
        try {
            client.open()
            var id: String? = null
            for (attempt in 1..5) {
                if (!scope.isActive) return true
                id = EcuLink.mutex.withLock { runCatching { client.getId(verbose = attempt == 1) }.onFailure { SsmTrace.log("SSM1: $it") }.getOrNull() }
                    ?.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                if (id != null) break
                Repo.link.value = LinkState.NO_ECU
                Repo.linkMessage.value = "Старый ЭБУ (SSM1) не отвечает. Зажигание включено?"
                delay(2000)
            }
            if (id == null) { SsmTrace.log("SSM1: no answer, an SSM2 connection next"); return false }
            Repo.settings.ssm1Rom = id
            val match = base.find(id)
            SsmTrace.log("SSM1 ROM $id: " + (match?.let { "${it.rom.name} (${it.rom.source})" + if (it.exact) "" else ", closest of the family" } ?: "unknown family"))
            if (match == null) {
                Repo.link.value = LinkState.NO_ECU
                Repo.linkMessage.value = "Старый ЭБУ (SSM1), ROM $id: такого ЭБУ пока нет в базе приложения. " +
                    "Отправьте журнал (Настройки → Система → Журнал обмена), его добавят"
                // keep the line until the unit goes quiet (the ignition off), then the usual reconnect
                while (scope.isActive) {
                    delay(5000)
                    if (EcuLink.mutex.withLock { runCatching { client.getId() }.getOrNull() } == null) return true
                }
                return true
            }
            val blocks = base.blocks(match.rom)
            val params = blocks.map { (mb, addr) -> kg.forester.sg.ssm.SsmP1Defs.param(mb, addr) }
            EcuLink.ssm1 = client
            Repo.ssm1.value = match
            Repo.settings.oldUnitCards = kg.forester.sg.ssm.SsmP1Defs.homeCards(match.rom.mbs.keys, Repo.settings.boostRom == match.romId)
            // «Динамика» and the rest ask this one: only a unit that gives a pressure is judged by it
            if ("MB_MAPREL" in match.rom.mbs) Repo.settings.carTurbo = "boost" in Repo.settings.oldUnitCards
            // the SVX's EG33 (FreeSSM's «1994 SVX», «3.3 MPFI») is the one six of these
            carNotFromRom(if (match.rom.name.contains("SVX") || match.rom.name.contains("3.3")) 6 else 4)
            Repo.obdMode.value = false
            Repo.ecuInit.value = null; Repo.ecuInitRaw.value = null
            Repo.tcuStatus.value = "АКПП: у старых ЭБУ (SSM1) не читается"
            Repo.checkEngine.value = null
            Repo.rrAvailable.value = params
            Repo.pollAddresses.value = blocks.size
            Repo.link.value = LinkState.CONNECTED
            Repo.linkMessage.value = "Старый ЭБУ (SSM1) · ${match.rom.name} · ROM $id" +
                (if (match.exact) "" else ". Адреса взяты у похожего ЭБУ этого семейства, проверьте показания") +
                ". Опрос медленный, пара обновлений в секунду"
            SsmTrace.polling = true
            codeWatch.newConnection(kg.forester.sg.data.Mono.ms())
            val fast = blocks.filter { kg.forester.sg.ssm.SsmP1Defs.baseKey(it.first.key) in kg.forester.sg.ssm.SsmP1Defs.FAST }
            val core = setOf("MB_TW", "MB_VB", "MB_ADVS", "MB_TIM", "MB_ALPHA", "MB_WGC", "MB_MAPREL", "MB_BAROKPA")
            // each value with its failed reads: one that stops answering goes (C-05, see Ssm1Values)
            val values = Ssm1Values()
            val fastKeys = fast.map { it.first.key }.toSet()
            val plan = Ssm1Plan()
            var rounds = 0
            var began = 0L
            var misses = 0
            // the bytes themselves, for the log: a sender says «pressure stands still», and only they tell whether the unit does
            val raws = java.util.TreeMap<Int, Int>()
            while (scope.isActive && !Repo.settings.demo && SensorBoxLink.ecuLease?.permitted != false && !kg.forester.sg.ecuflash.EcuFlash.busy) {
                val now = System.currentTimeMillis()
                val ticked = Repo.settings.watchIds + Repo.internalWatch.value
                // the snapshot's slower values and what is ticked on «Датчики»: a few of them a round (see Ssm1Plan)
                val slow = blocks.filter { (mb, _) ->
                    fast.none { f -> f.first.key == mb.key } && (kg.forester.sg.ssm.SsmP1Defs.baseKey(mb.key) in core ||
                        kg.forester.sg.ssm.SsmP1Defs.standsIn(mb.key) ||
                        kg.forester.sg.ssm.SsmP1Defs.PREFIX + mb.key in ticked)
                }
                val asked = plan.next(slow.map { it.first.key }, if (client.quick) Ssm1Plan.SLOTS_QUICK else Ssm1Plan.SLOTS)
                val round = fast + slow.filter { it.first.key in asked }
                // the pace in the log, once it has settled: how fast these units go is known from a few cars only
                if (rounds == PACE_FROM) began = now
                if (rounds++ == PACE_TO) {
                    SsmTrace.log("SSM1: ${(now - began) / (PACE_TO - PACE_FROM)} ms a round, ${round.size} values of ${fast.size + slow.size}" +
                        if (client.quick) "" else ", with the pause", keep = true)
                    SsmTrace.log("SSM1 bytes: " + raws.entries.joinToString(" ") { "%04X=%02X".format(it.key, it.value) }, keep = true)
                }
                var got = 0
                for ((mb, addr) in round) {
                    if (!scope.isActive) break
                    val raw = EcuLink.mutex.withLock { runCatching { client.readByte(addr) }.getOrNull() }
                    if (raw == null) { values.read(mb.key, null); continue }
                    got++
                    raws[addr] = raw
                    values.read(mb.key, mb.value(raw))
                }
                if (got == 0) {
                    tracker.tick(now)
                    if (++misses >= 3) break
                    continue
                }
                misses = 0
                Repo.rrPolled.value = kg.forester.sg.ssm.SsmP1Defs.logged(params, ticked)
                val fresh = values.fresh(fastKeys, fastKeys + slow.map { it.first.key })
                Repo.rrValues.value = fresh.mapKeys { kg.forester.sg.ssm.SsmP1Defs.PREFIX + it.key }
                onSnapshot(kg.forester.sg.ssm.SsmP1Defs.snapshot(fresh, now), now)
            }
            Repo.link.value = LinkState.NO_ECU
            Repo.linkMessage.value = "Связь со старым ЭБУ (SSM1) потеряна"
            return true
        } finally {
            SsmTrace.polling = false
            EcuLink.ssm1 = null
            Repo.ssm1.value = null
            Repo.rrAvailable.value = emptyList(); Repo.rrPolled.value = emptyList(); Repo.rrValues.value = emptyMap()
            closeLogs()
            runCatching { client.stop() }
            runCatching { client.close() }
        }
    }

    /**
     * Standard OBD-II on a bare KKL cable (no ELM327), for a car that does not answer SSM: KWP2000 fast init, then the
     * 5-baud init (KWP2000 or ISO 9141-2 by the key bytes). The port goes back to the SSM transport afterwards.
     */
    private fun kklObd(port: UsbSerialPort): ObdLink? {
        Repo.linkMessage.value = "SSM молчит, пробую OBD-II по K-line (KWP2000, ISO 9141-2)…"
        val p = kg.forester.sg.ssm.UsbKLinePort(port)
        return runCatching { p.open(); kg.forester.sg.ssm.KLineObd.open(p) }.onFailure { SsmTrace.log("K-line OBD: $it") }.getOrNull()
            ?: run { p.close(); null }
    }

    /**
     * The OBDb set downloaded for this car (Настройки на «Датчиках»), when switched on: the model the driver picked,
     * else the only set of the VIN's make there is. CAN only (see [kg.forester.sg.ssm.Obdb]).
     */
    private fun obdbPoller(vin: String?): kg.forester.sg.ssm.Obdb.Poller? {
        val s = Repo.settings
        if (!s.obdbOn) return null
        val repo = s.obdbRepo.ifEmpty {
            val make = vin?.let { runCatching { kg.forester.sg.data.Brands.get(this).makeFromVin(it) }.getOrNull() } ?: return null
            val prefixes = kg.forester.sg.ssm.Obdb.makePrefixes(make.slug).map { it.lowercase() + "-" }
            kg.forester.sg.ssm.Obdb.dir(filesDir).listFiles()?.map { it.name.removeSuffix(".json") }
                ?.filter { n -> prefixes.any { n.lowercase().startsWith(it) } }?.singleOrNull() ?: return null
        }
        val f = kg.forester.sg.ssm.Obdb.file(filesDir, repo) ?: return null
        val year = vin?.let { kg.forester.sg.ssm.Obdb.modelYear(it) }
        val cmds = runCatching { kg.forester.sg.ssm.Obdb.parse(f.readText(), year) }.onFailure { SsmTrace.log("OBDb $repo: $it") }.getOrNull() ?: return null
        SsmTrace.log("OBDb $repo (${year ?: "год ?"}): ${cmds.size} requests, ${cmds.sumOf { it.signals.size }} signals")
        return kg.forester.sg.ssm.Obdb.Poller(cmds).takeIf { cmds.isNotEmpty() }
    }

    private var ecuAvail: List<RrParam> = emptyList()
    private var tcuAvail: List<RrParam> = emptyList()
    private val ecuWatch = Watch(SsmClient.ECU, tcu = false)
    /** Hand-set capability bits on addresses the ECU lacks: their 0xFF/0x00 answers left out (S-05). */
    private val handBits = HandBits()

    /** The watched lists that streamed, by ROM, in this run of the service (see StreamExtras.before). */
    private val streamedWatch = HashSet<String>()

    private fun watchKey(rom: String, addrs: IntArray) = rom.uppercase() + ":" + addrs.sorted().joinToString(",")

    /** What [probeAvcs] found per ROM in this run of the service, by id: the parameter kept, or null (refused, junk). */
    private val avcsFound = HashMap<String, MutableMap<String, RrParam?>>()
    private val avcsJunk = AvcsProbe.Junk()

    private fun avcsKept(rom: String): List<RrParam> = synchronized(avcsFound) { avcsFound[rom.uppercase()]?.values?.filterNotNull().orEmpty() }

    private fun avcsDropped(rom: String, ids: Set<String>) = synchronized(avcsFound) {
        avcsFound[rom.uppercase()]?.let { m -> ids.forEach { m[it] = null } }
    }

    /**
     * «AVCS: обе стороны» or «Ток клапанов AVCS» on: the values of those this ECU's capability bits leave out are read
     * once per ROM and run (see [AvcsProbe]), one request, each address alone if it is refused; the sane ones join the
     * ECU's list. An ECU that ignores an unknown address costs at most the request and two single ones (then the rest
     * wait for the next probe); its silence there sets no long gap for the connection, and a silence that isn't the
     * ECU's ([known], an address of the regular list, unanswered too: the cable, a mute) is not kept as «refused».
     */
    private suspend fun probeAvcs(client: SsmClient, init: EcuInit, known: Int?) {
        val s = Repo.settings
        val rom = init.romId.uppercase()
        val found = synchronized(avcsFound) { avcsFound.getOrPut(rom) { HashMap() } }
        if (s.avcsBoth || s.avcsCurrent) {
            val listed = RomRaider.available(this, init, false).filter { !it.desc.startsWith(AvcsProbe.NOTE) }.map { it.id }.toSet()
            val cands = AvcsProbe.candidates(rom, init.capabilities, RomRaider.load(this), listed, s.avcsBoth, s.avcsCurrent)
                .filter { synchronized(avcsFound) { it.id !in found } }
            if (cands.isNotEmpty()) {
                val kl = client.transport as? kg.forester.sg.ssm.KLineTransport
                val gapBefore = kl?.longGap
                val raw = EcuLink.mutex.withLock { client.read(cands.map { it.addr }.toIntArray()) }
                // an ECU that lets a request with one unknown address pass in silence: each one alone, two silent in a row
                // and the rest wait
                val each = if (raw != null) AvcsProbe.Singles(cands.zip(raw.toList()), emptyList())
                    else AvcsProbe.singles(cands) { p -> EcuLink.mutex.withLock { client.read(intArrayOf(p.addr)) }?.firstOrNull() }
                // the silence the ECU's own refusal only if it still answers a known address now
                val alive = raw != null || (known != null && EcuLink.mutex.withLock { client.read(intArrayOf(known)) } != null)
                // the probe's own timeouts are no mute of the ECU's: its long gap off again once the ECU answers
                if (alive && kl != null && gapBefore == false && kl.longGap) {
                    kl.longGap = false
                    SsmTrace.log("AVCS: the probe's unanswered addresses, not a mute: no long gap")
                }
                val got = each.got
                val kept = AvcsProbe.accepted(got.map { it.first }, got.map { it.second }.toByteArray(), listed)
                synchronized(avcsFound) { found.putAll(AvcsProbe.outcome(got.map { it.first }, kept, if (alive) each.silent else emptyList())) }
                SsmTrace.log("AVCS: ${cands.joinToString(" ") { it.id }} not in ROM $rom's capability bits, read " +
                    (if (raw == null) "one by one: " else "once: ") + got.joinToString(" ") { "${it.first.id}=%02X".format(it.second) } +
                    (if (each.silent.isNotEmpty()) ", silent ${each.silent.joinToString(" ") { it.id }}" + (if (alive) "" else " (the ECU silent to a known address too: tried again later)") else "") +
                    ", kept ${kept.joinToString(" ") { it.id }.ifEmpty { "none" }}", keep = true)
            }
        }
        ecuWatch.setProbed(avcsKept(rom))
    }

    /**
     * [EcuParams.decode], with the read shown to [handBits] first: of a [round] in turns only what it asked for (a byte
     * carried over ten rounds counted as ten readings, and a value two real ones old was dropped as junk).
     */
    private fun decodeEcu(addrs: IntArray, raw: ByteArray, now: Long, skip: Set<Int>, round: PlainRound? = null): kg.forester.sg.ssm.EcuSnapshot {
        handBits.see(round?.asked ?: addrs, round?.got ?: raw, now)
        return EcuParams.decode(addrs, raw, now, skip, round?.ages)
    }
    private val tcuWatch = Watch(SsmClient.TCU, tcu = true)

    private fun publishWatch() {
        // the own CAN channels while an OpenPort listens to the bus: on «Датчики», cards and in the log as with a CANable
        val can = if (Repo.settings.canListen) kg.forester.sg.data.CanChannels.list().map { it.toParam() } else emptyList()
        Repo.rrAvailable.value = ecuAvail + tcuAvail + can
        Repo.rrPolled.value = ecuWatch.params + tcuWatch.params + can
    }

    /**
     * The parameters ticked on the «Датчики» screen that one unit has, read in a request of their own after the
     * regular one: an address this ECU does not know can then only cost these, not the gauges.
     */
    private inner class Watch(private val dest: Int, private val tcu: Boolean) {
        var params: List<RrParam> = emptyList()
            private set
        private var avail: List<RrParam> = emptyList()
        private var all: List<RrParam> = emptyList()
        private var addrs = IntArray(0)
        private var version = -1
        private var fails = 0

        /** The base and, for the engine unit, the driver's own values: a formula may use any of them. */
        private fun defs() = RomRaider.load(this@EcuService) +
            if (tcu) emptyList() else kg.forester.sg.data.CustomParams.list().map { it.toParam() }

        /** The CarBerry's own VE ticked once by itself, at a connection or at the profile's choice; if unticked, it stays so. */
        private fun tickVe() {
            val s = Repo.settings
            if (!tcu && !s.carberryVeTicked && avail.any { it.id == RomRaider.CARBERRY_VE }) {
                s.carberryVeTicked = true
                s.watchIds = s.watchIds + RomRaider.CARBERRY_VE
            }
        }

        /** The AVCS values this ECU's bits leave out but a read found there (AvcsProbe): listed with the rest. */
        private var probed: List<RrParam> = emptyList()

        private fun withProbed(a: List<RrParam>): List<RrParam> = if (tcu || probed.isEmpty()) a else a + probed.filter { p -> a.none { it.id == p.id } }

        /** [ps] become this ECU's probed AVCS values (see [probeAvcs]): on «Датчики», for the guard's roles and the log. */
        fun setProbed(ps: List<RrParam>) {
            if (tcu || ps.map { it.id } == probed.map { it.id }) return
            probed = ps
            avail = withProbed(avail.filter { !it.desc.startsWith(AvcsProbe.NOTE) })
            ecuAvail = avail
            version = -1
            publishWatch()
        }

        fun setup(init: EcuInit) {
            all = kg.forester.sg.ssm.RomFacts.fixed(defs(), init.romId)
            profile = Repo.settings.loggerProfile
            probed = if (tcu) emptyList() else avcsKept(init.romId)
            avcsJunk.clear()
            if (!tcu && guard.trust.start(init.romId)) Repo.rrDistrust.value = emptySet()
            avail = withProbed(RomRaider.available(this@EcuService, init, tcu, profile))
            this.init = init
            custom = Repo.customVersion.value
            defsSeen = Repo.defsVersion.value
            if (tcu) tcuAvail = avail else ecuAvail = avail
            tickVe()
            SsmTrace.log("RomRaider: ${avail.size} parameters for ${if (tcu) "TCU" else "ECU"} ROM ${init.romId}")
            if (!tcu) RomRaider.misplacedNote(init.romId)?.let { SsmTrace.log(it) }
            version = -1
            params = emptyList()
            publishWatch()
        }

        fun clear() {
            avail = emptyList(); params = emptyList(); addrs = IntArray(0)
            if (tcu) tcuAvail = emptyList() else ecuAvail = emptyList()
            publishWatch()
        }

        private var internal: Set<String> = emptySet()
        private var init: EcuInit? = null
        private var custom = 0
        /** [Repo.defsVersion] the list was made with: the driver's own RomRaider files and their roles. */
        private var defsSeen = 0
        /** The SSM logger profile the list was made with (CarBerry 4.2 adds its channels for one ROM). */
        private var profile = "stock"

        /** What to read for the ticked parameters. */
        val addresses: IntArray get() = addrs

        private var wholeOf: List<RrParam>? = null
        private var whole: List<IntArray> = emptyList()

        /** The addresses of each watched value longer than a byte (see SsmClient.wholeValues). */
        fun wholeValues(): List<IntArray> {
            val ps = params
            if (wholeOf !== ps) { whole = ps.map { it.addresses }.filter { it.size > 1 }; wholeOf = ps }
            return whole
        }
        /** The last read of [addresses] on their own was answered: they can join the engine unit's stream. */
        var answers = false
            private set

        /** This very list has been answered once: see [missed]. */
        private var answered = false

        /** Brings the list up to date with the ticks and the own addresses; true when it changed. */
        fun refresh(): Boolean {
            // own addresses or definition files added or edited while connected, or another logger profile: the list of what this unit has changes
            // (a file put into the open folder is noticed here, every few seconds)
            kg.forester.sg.data.EcuDefs.stamp(this@EcuService)
            val newProfile = !tcu && profile != Repo.settings.loggerProfile
            if (custom != Repo.customVersion.value || defsSeen != Repo.defsVersion.value || newProfile) {
                if (newProfile) {
                    profile = Repo.settings.loggerProfile
                    // the channels the old list had must not stay on the screens with their last values
                    val gone = avail.map { it.id }.toSet()
                    Repo.rrValues.update { it - gone }
                }
                custom = Repo.customVersion.value
                // the driver's own file may bring the right addresses: judged afresh
                if (!tcu && defsSeen != Repo.defsVersion.value && guard.trust.reset()) Repo.rrDistrust.value = emptySet()
                defsSeen = Repo.defsVersion.value
                all = kg.forester.sg.ssm.RomFacts.fixed(defs(), init?.romId.orEmpty())
                init?.let { avail = withProbed(RomRaider.available(this@EcuService, it, tcu, profile)); if (tcu) tcuAvail = avail else ecuAvail = avail; tickVe() }
                // the new ones behind a hand-set capability bit are looked at too (HandBits)
                if (!tcu) handBits.extend(avail, all)
                version = -1
            }
            if (version == Repo.watchVersion.value && internal == Repo.internalWatch.value) return false
            version = Repo.watchVersion.value
            internal = Repo.internalWatch.value
            ticked = Repo.settings.watchIds
            val ids = ticked + internal
            params = avail.filter { it.id in ids }
            addrs = RomRaider.readList(params, all)
            fails = 0
            answers = false
            answered = false
            publishWatch()
            return true
        }

        /**
         * [poll] after a read of [have] ([haveRaw] in its order): only the addresses that read lacks are asked for. A
         * Legacy BP read 0x09 0x0A 0x0E 0x0F 0x1C 0x3A 0x3C twice a cycle, in the regular list and again here.
         */
        suspend fun pollAlongside(
            client: SsmClient, have: IntArray, haveRaw: ByteArray, later: Set<Int> = emptySet(), asked: IntArray = have, got: ByteArray = haveRaw,
        ) {
            refresh()
            if (addrs.isEmpty()) return
            // [later]: the slow round's, not this round (see SlowRound)
            val missing = addrs.filter { it !in have && it !in later }.toIntArray()
            if (missing.isEmpty() && addrs.any { it in later && it !in have }) return take(have, haveRaw, asked, got)
            if (missing.size == addrs.size) return poll(client)
            val raw = if (missing.isEmpty()) ByteArray(0) else EcuLink.mutex.withLock { client.read(missing, dest) }
            if (raw == null) return missed(client)
            fails = 0
            answers = true
            answered = true
            take(have + missing, haveRaw + raw, asked + missing, got + raw)
        }

        suspend fun poll(client: SsmClient) {
            refresh()
            if (addrs.isEmpty()) return
            val raw = EcuLink.mutex.withLock { client.read(addrs, dest) }
            if (raw == null) return missed(client)
            fails = 0
            answers = true
            answered = true
            take(addrs, raw)
        }

        /**
         * The list got no answer: refused after [REFUSED] misses, more on an ECU that loses requests (45 of 100 of a long
         * one on the A41009). A list this unit has answered before is not refused, whatever it is silent from.
         */
        private suspend fun missed(client: SsmClient) {
            answers = false
            if (++fails >= (if (lostRequests.lossy(init?.romId.orEmpty())) 2 * REFUSED else REFUSED) && !answered) prune(client)
        }

        /**
         * The ticked parameters' values out of a read of [read] ([raw] in its order) that has their addresses. [asked] with
         * [got]: what of it was really read now, the rest carried over (see [SlowPoll]).
         */
        fun take(read: IntArray, raw: ByteArray, asked: IntArray = read, got: ByteArray = raw) {
            if (params.isEmpty()) return
            val was = Repo.rrValues.value
            show(was, withoutHandJunk(was.with(params, read, raw, asked), asked, got))
        }

        /**
         * [next], made of the values as they were ([was]), into [Repo.rrValues]. Not once the link is gone: linkLossWatch
         * wipes them from another thread, and a write made from what was there before it brought them all back.
         */
        private fun show(was: Map<String, Double>, next: Map<String, Double>) {
            val put = next.filter { (id, v) -> was[id] != v }
            val drop = was.keys - next.keys
            Repo.rrValues.update { if (Repo.link.value == LinkState.CONNECTED) it + put - drop else it }
        }

        /**
         * These values with those of [list] out of a read of [read]: one that has none in it now (the load per revolution
         * with the engine stopped, see RomRaider.noValue; a stub, see Unread) is taken out, not left at its last number. Only what is in [asked] was read just now.
         */
        private fun Map<String, Double>.with(list: List<RrParam>, read: IntArray, raw: ByteArray, asked: IntArray = read): Map<String, Double> {
            val got = RomRaider.decode(list, read, raw, all)
            val fresh = if (tcu || asked === read) got.keys
                else list.filter { it.id in got && RomRaider.readList(listOf(it), all).all { a -> a in asked } }.map { it.id }.toSet()
            if (!tcu) {
                guard.paramsRead(fresh)
                kg.forester.sg.data.RrAge.note(list.filter { it.id in fresh && it.units != "°C" }.map { it.id })
            }
            val none = RomRaider.noValue(list, got.keys, read, all)
            if (!tcu) guard.trust.read(list, got.filterKeys { it in fresh }, kg.forester.sg.data.Mono.ms())
            val out = kg.forester.sg.data.Unread.strip((if (none.isEmpty()) this else this - none) + got, list)
            return if (tcu || guard.trust.dropped.isEmpty()) out else out - guard.trust.dropped
        }

        /** [v] less what a hand-set capability bit lets in while it is looked at or once found junk (HandBits). */
        private fun withoutHandJunk(v: Map<String, Double>, read: IntArray, raw: ByteArray): Map<String, Double> {
            if (tcu) return v
            // a probed AVCS value gone out of range for good: RAM that held a likely byte at the probe, let go
            if (probed.isNotEmpty()) {
                val drop = avcsJunk.see(probed.filter { it.addr in read }.map { it.id }.toSet(), v)
                if (drop.isNotEmpty()) {
                    SsmTrace.log("AVCS: ${drop.joinToString(" ")} out of range ${AvcsProbe.JUNK_READS} reads running, no longer read")
                    avcsDropped(Repo.ecuInit.value?.romId.orEmpty(), drop)
                    setProbed(probed.filter { it.id !in drop })
                    return withoutHandJunk(v - drop, read, raw)
                }
            }
            handBits.see(read, raw, System.currentTimeMillis())
            val hidden = handBits.hiddenIds()
            return if (hidden.isEmpty()) v else v - hidden
        }

        /**
         * The watched addresses [base] lacks, whole parameters only while they fit in [room] (see [StreamExtras.fit]):
         * a 4-byte value cut after two of its bytes read as nonsense.
         */
        fun extraFor(base: IntArray, room: Int): IntArray =
            StreamExtras.fit(base, params.map { RomRaider.readList(listOf(it), all) }, room)

        /** The driver's ticks as of the last [refresh]: a ticked parameter is read every round, a role of it or not. */
        var ticked: Set<String> = emptySet()
            private set
        private var onlyParams: List<RrParam>? = null
        private var onlyFor: List<RrParam>? = null
        private var only: Set<Int> = emptySet()

        /**
         * The addresses only those of [list] that are watched read (the slow round's, see SlowRound): none another
         * watched parameter needs too, none of a parameter the driver ticked. Worked out again when either list changes.
         */
        fun onlyOf(list: List<RrParam>): Set<Int> {
            if (onlyParams === params && onlyFor == list) return only
            onlyParams = params
            onlyFor = list
            val mine = params.filter { it in list && it.id !in ticked }
            val others = RomRaider.readList(params.filter { it !in mine }, all).toHashSet()
            only = if (mine.isEmpty()) emptySet() else RomRaider.readList(mine, all).filterTo(HashSet()) { it !in others }
            return only
        }

        /**
         * The addresses [base] lacks of those of [list] that are watched, whole parameters within [room] (see
         * [StreamExtras.fit]), once the watched list has answered in a read: each one known to the ECU.
         */
        fun provenFor(base: IntArray, list: List<RrParam>, room: Int): IntArray =
            if (!answers) IntArray(0) else StreamExtras.fit(base, list.filter { it in params }.map { RomRaider.readList(listOf(it), all) }, room)

        /** The addresses of [list], if all of it is watched and has answered in a read: safe for a stream or a short list. */
        fun proven(list: List<RrParam>): IntArray {
            if (!answers) return IntArray(0)
            val out = RomRaider.readList(list.filter { it in params }, all)
            return if (out.all { it in addrs }) out else IntArray(0)
        }

        /** Only the values of [list] out of a read that has their addresses. */
        fun takeOnly(list: List<RrParam>, read: IntArray, raw: ByteArray) {
            if (list.isEmpty()) return
            val was = Repo.rrValues.value
            show(was, withoutHandJunk(was.with(list, read, raw), read, raw))
        }

        /** The unit keeps refusing the request: keep only the parameters that answer on their own. */
        private suspend fun prune(client: SsmClient) {
            val ok = params.filter { p ->
                val a = RomRaider.readList(listOf(p), all)
                a.isNotEmpty() && EcuLink.mutex.withLock { client.read(a, dest) } != null
            }
            val dropped = params - ok.toSet()
            SsmTrace.log("RomRaider: dropped ${dropped.joinToString(" ") { it.id }}")
            // no longer read: a dash, not the last number for the rest of the connection
            val gone = dropped.map { it.id }.toSet()
            Repo.rrValues.update { it - gone }
            params = ok
            addrs = RomRaider.readList(params, all)
            fails = 0
            publishWatch()
        }
    }

    /**
     * The SG answers the whole list at once. Other ECUs stay silent when one address in the request is
     * unknown to them, so fall back to the addresses the init marks as supported, then probe one by one.
     */
    private suspend fun choosePollAddresses(client: SsmClient, init: EcuInit): Chosen? {
        var last: Chosen? = null
        suspend fun works(a: IntArray) = a.isNotEmpty() && (1..2).any {
            EcuLink.mutex.withLock { client.read(a) }?.also { raw -> last = Chosen(a, raw, kg.forester.sg.data.Mono.ms()) } != null
        }
        fun chosen(a: IntArray) = last?.takeIf { it.addrs.contentEquals(a) } ?: Chosen(a, null, 0L)

        val extra = EcuParams.optionalSupported(init)
        // this ECU has answered the two together before: one request, not two
        val whole = EcuParams.basePoll(init) + extra
        if (extra.isNotEmpty() && Repo.settings.wholePoll(init.romId, whole) && works(whole)) return chosen(whole)
        val base = chooseBaseAddresses(client, init, ::works) ?: return null
        if (extra.isNotEmpty() && works(base + extra)) {
            if ((base + extra).contentEquals(whole)) Repo.settings.setWholePoll(init.romId, whole)
            return chosen(base + extra)
        }
        return chosen(base)
    }

    /** The regular list of a connection: [addrs], with the bytes ([raw], null: none) they were answered with at [atMs] (see Mono). */
    private class Chosen(val addrs: IntArray, val raw: ByteArray?, val atMs: Long)
    /** The VIN each ECU gave (by ROM) and when it was read (elapsed ms): not asked again at every reconnect of a drive. */
    private val vins = HashMap<String, Pair<String, Long>>()

    private suspend fun chooseBaseAddresses(
        client: SsmClient, init: EcuInit, works: suspend (IntArray) -> Boolean,
    ): IntArray? {
        val full = EcuParams.basePoll(init)
        if (works(full)) return full
        val caps = EcuParams.supported(init)
        SsmTrace.log("full list failed, capability list: ${caps.joinToString(" ") { "%02X".format(it) }}")
        if (caps.size < full.size && works(caps)) return caps
        Repo.linkMessage.value = "Подбираю параметры ЭБУ ${init.romId}…"
        val ok = full.filter { a -> EcuLink.mutex.withLock { client.read(intArrayOf(a)) } != null }.toIntArray()
        SsmTrace.log("probed: ${ok.joinToString(" ") { "%02X".format(it) }}")
        return ok.takeIf { it.isNotEmpty() && works(it) }
    }

    /**
     * Once per connection, only where the init says the ECU has it (FreeSSM's flag bytes, + 8 in our numbering):
     * the VIN (byte 36 bit 0: a 3-byte pointer at 0xDA, 17 ASCII bytes there) and the test mode connectors
     * (byte 11 bit 5: 0x61 bit 5). Joined green connectors make the check engine lamp blink and store false codes.
     * [between] two of them the needles are read on.
     */
    private suspend fun connectChecks(client: SsmClient, init: EcuInit, between: suspend () -> Unit = {}) {
        if (Repo.vin.value.isEmpty() && init.supports(44, 0)) {
            val p = EcuLink.mutex.withLock { client.read(intArrayOf(0xDA, 0xDB, 0xDC)) }
            if (p != null && p.size == 3) {
                val at = ((p[0].toInt() and 0xFF) shl 16) or ((p[1].toInt() and 0xFF) shl 8) or (p[2].toInt() and 0xFF)
                val raw = EcuLink.mutex.withLock { SsmTrace.muted { client.read(IntArray(17) { at + it }) } }
                val vin = raw?.map { (it.toInt() and 0xFF).toChar() }?.joinToString("")?.trim()
                if (vin != null && vin.length == 17 && vin.all { it.isLetterOrDigit() }) {
                    Repo.vin.value = vin
                    vins[init.romId] = vin to android.os.SystemClock.elapsedRealtime()
                }
                SsmTrace.log(if (vin != null) "VIN read ok, ${vin.length} bytes" else "VIN read failed")
            }
            between()
        }
        // on CAN the same unit also answers standard OBD-II: one request (mode 09 PID 02) for a VIN SSM did not give
        if (Repo.vin.value.isNullOrEmpty() && client.transport.isCan) {
            val r = EcuLink.mutex.withLock { SsmTrace.muted { runCatching { client.transport.exchange(SsmClient.ECU, byteArrayOf(0x09, 0x02)) }.getOrNull() } }
            val vin = r?.takeIf { it.size > 3 && it[0] == 0x49.toByte() && it[1] == 0x02.toByte() }?.let { Obd2.vinOf(it.copyOfRange(3, it.size)) }
            SsmTrace.log(if (vin != null) "VIN read ok, ${vin.length} bytes (OBD 09 02)" else "VIN read failed (OBD 09 02)")
            if (vin != null) Repo.vin.value = vin
        }
        if (init.supports(19, 5)) {
            val t = EcuLink.mutex.withLock { client.read(intArrayOf(0x61)) }
            SsmTrace.log("diag: 0x61=${t?.firstOrNull()?.let { "%02X".format(it.toInt() and 0xFF) } ?: "—"}", keep = true)
            if (t != null && t.isNotEmpty() && (t[0].toInt() shr 5) and 1 == 1) {
                Alerts.raise(
                    "testMode", "ЭБУ видит замкнутые разъёмы тест-режима (зелёные, под рулём): «чек» мигает и ЭБУ может записать " +
                        "ложные ошибки. Разъедините их, если не проводите диагностику. Тот же признак может дать кабель, " +
                        "вставленный в разъём до включения зажигания: попробуйте вынуть его и включить зажигание ещё раз", Alerts.Level.WARN, 60 * 60_000L,
                )
            }
        }
    }

    /**
     * Once per ROM id (kept in the settings, so a reconnect costs nothing): the ROM's own IAM constants for the guard
     * and, where the ROM has both P90 and E31, the two compared in the trace to see which is right. Nothing of this is
     * polled. The constants are read one by one and the first refusal stops it and counts a failed connection; after 3
     * of them the ROM is left alone for 30 days ([EngineGuard.shouldReadRomIam]), a success clears the count.
     */
    private suspend fun readRomIam(client: SsmClient, init: EcuInit) {
        val rom = init.romId.uppercase()
        val s = Repo.settings
        val cache = runCatching { JSONObject(s.romIamCache) }.getOrDefault(JSONObject())
        val e = cache.optJSONObject(rom) ?: JSONObject().also { cache.put(rom, it) }
        val all = RomRaider.available(this, init, false)
        suspend fun value(p: RrParam): Double? {
            val raw = EcuLink.mutex.withLock { runCatching { client.read(p.addresses) }.getOrNull() } ?: return null
            return RomRaider.decode(listOf(p), p.addresses, raw, all)[p.id]
        }
        fun f(k: String) = if (e.has(k)) e.getDouble(k).toFloat() else null
        val consts = RomRaider.romConstants(rom)
        val now = System.currentTimeMillis()
        if (consts.isNotEmpty() && (e.has("IAM_INIT") || EngineGuard.shouldReadRomIam(e.optInt("failures"), e.optLong("lastTry"), now))) {
            if (!e.has("IAM_INIT")) {
                val got = LinkedHashMap<String, Float>()
                for (p in consts) { got[p.id] = value(p)?.toFloat() ?: break }
                val ok = got.size == consts.size
                if (ok) { got.forEach { (k, v) -> e.put(k, v.toDouble()) }; e.remove("failures") }
                else { e.put("failures", e.optInt("failures") + 1); e.put("lastTry", now) }
                SsmTrace.log("rom iam $rom: $got" + if (ok) "" else " refused (${e.optInt("failures")})", keep = true)
                s.romIamCache = cache.toString()
            }
            if (e.has("IAM_INIT")) guard.romIam = EngineGuard.RomIam(f("IAM_INIT"), f("IAM_CUT"), f("IAM_RESTORE"), f("IAM_STEP")).checked()
        }
        val both = listOf("P90", "E31").mapNotNull { id -> all.firstOrNull { it.id == id } }
        if (both.size == 2 && !e.optBoolean("compared")) {
            val v = both.map { p -> value(p)?.toFloat()?.let { EngineGuard.iamOf(it, p.units) } }
            SsmTrace.log("iam $rom: P90 ${v[0]}, E31 ${v[1]}" + if (v[0] != null && v[1] != null && kotlin.math.abs(v[0]!! - v[1]!!) >= 0.02f) " DIFFER" else "", keep = true)
            e.put("compared", true)
            s.romIamCache = cache.toString()
        }
    }

    /**
     * The rare look at the trouble codes behind the check-engine icon (see [CodeWatch]), between two regular reads. A unit
     * that gives no answer keeps its last count: one lost request must not put the icon out.
     */
    /** The codes' look when [codeWatch] says so; by the clock that never jumps (see Mono). */
    private suspend fun checkCodes(streaming: Boolean = false, fragile: Boolean = false, moving: Boolean = false, between: suspend () -> Unit = {}) {
        val now = kg.forester.sg.data.Mono.ms()
        // begun in parts beside a stream that is no more, or that is spared now
        if (codeParts.drop()) codeWatch.cutShort(now)
        if (!codeWatch.due(now, streaming, fragile, moving)) return
        codeWatch.done(now)
        // a failed look is only a missed check-engine icon, never a reason to drop the polling
        val ecuCodes = runCatching { Repo.ecuInit.value?.let { kg.forester.sg.ui.DtcRepo.readCurrent(kg.forester.sg.ui.DtcRepo.defs(this, it), SsmClient.ECU, it.romId, between) } }
            .onFailure { SsmTrace.log("codes: ECU read failed: ${it.message}") }.getOrNull()
        // the transmission only after the engine answered: two more long requests on a line that just lost one
        val tcuCodes = if (Repo.settings.gearbox == "mt" || ecuCodes == null) null
            else runCatching { Repo.tcuInit.value?.let { between(); kg.forester.sg.ui.DtcRepo.readCurrent(kg.forester.sg.ui.DtcRepo.defs(this, it), SsmClient.TCU, it.romId, between) } }
                .onFailure { SsmTrace.log("codes: TCU read failed: ${it.message}") }.getOrNull()
        codesRead(ecuCodes, tcuCodes)
    }

    /**
     * The same while the stream runs on an ECU that is not fragile: in parts ([CodeParts]), each a stop of its own. Asked
     * for by the driver it is made whole, at once. With an automatic it doesn't wait for a standstill: the transmission's
     * turns stop the stream for as long anyway, and until 1.0-beta36 the look went in one of those.
     */
    private suspend fun codesBesideStream(client: SsmClient, load: StreamLoad, fragile: Boolean, moving: Boolean) {
        if (fragile || codeWatch.askedNow) { checkCodes(client.streaming, fragile, moving); return }
        val now = kg.forester.sg.data.Mono.ms()
        if (!codeParts.going) {
            val manual = Repo.settings.gearbox == "mt"
            if (!codeWatch.due(now, streaming = manual, moving = moving)) return
            val engine = Repo.ecuInit.value ?: return
            val gearbox = if (manual) null else Repo.tcuInit.value
            codeWatch.done(now)
            codeUnits = engine to gearbox
            val dtc = kg.forester.sg.ui.DtcRepo
            if (!codeParts.start(now, dtc.currentAddrs(dtc.defs(this, engine)), gearbox?.let { dtc.currentAddrs(dtc.defs(this, it)) })) { codePartsRead(); return }
        }
        if (!client.streaming) return
        val part = codeParts.next(now, System.currentTimeMillis() - load.startMs) ?: return
        val raw = runCatching { EcuLink.use { it.read(part.addrs, if (part.tcu) SsmClient.TCU else SsmClient.ECU) } }
            .onFailure { SsmTrace.log("codes: ${if (part.tcu) "TCU" else "ECU"} read failed: ${it.message}") }.getOrNull()
        load.codesStop = true
        if (codeParts.take(kg.forester.sg.data.Mono.ms(), part, raw) != CodeParts.After.MORE) codePartsRead()
    }

    /** The last part is in, or the engine unit let one pass. */
    private fun codePartsRead() {
        val (engine, gearbox) = codeUnits ?: return
        codeUnits = null
        val dtc = kg.forester.sg.ui.DtcRepo
        codesRead(codeParts.engine?.let { dtc.currentOf(dtc.defs(this, engine), it, SsmClient.ECU, engine.romId) },
            gearbox?.let { g -> codeParts.gearbox?.let { dtc.currentOf(dtc.defs(this, g), it, SsmClient.TCU, g.romId) } })
    }

    /** What a look found, null for a unit that did not answer or was not asked: the icon and the journal. */
    private fun codesRead(ecuCodes: List<kg.forester.sg.ui.DtcDef>?, tcuCodes: List<kg.forester.sg.ui.DtcDef>?) {
        val ecu = ecuCodes?.size
        val tcu = if (Repo.settings.gearbox == "mt") 0 else tcuCodes?.size
        // a fragile ECU's first look that found codes is made again when its start-up checks are over (CodeWatch.found)
        // (a manual car's lost look said «none» until beta27: no transmission to ask counted as its answer)
        if (ecu == null) { codeWatch.lost(kg.forester.sg.data.Mono.ms()); return }
        val settled = codeWatch.found(kg.forester.sg.data.Mono.ms(), (ecu ?: 0) + (tcu ?: 0) > 0)
        val old = Repo.checkEngine.value
        // no codes before the ECU's start-up checks are over is not known yet, not «none»
        if (!settled && (ecu ?: 0) + (tcu ?: 0) == 0 && old == null) return
        Repo.checkEngine.value = CheckEngine(ecu ?: old?.engine ?: 0, tcu ?: old?.gearbox ?: 0)
        if (settled && codeWatch.startUpOver(kg.forester.sg.data.Mono.ms())) CodeJournal.look(ecuCodes, tcuCodes)
    }

    /** The transmission unit answers at 0x18 on the same K-line; poll it every few ECU cycles. */
    private suspend fun pollTcu(client: SsmClient, now: Long) {
        var addrs = tcuAddrs
        if (addrs == null) {
            if (now < tcuNextTryMs) return
            val init = tcuInEngine ?: EcuLink.mutex.withLock { client.init(SsmClient.TCU) }
                ?: Repo.ecuInit.value?.takeIf { !tcuAnswered && TcuParams.inEngine(client.engineAt, it) }?.also {
                    tcuInEngine = it
                    SsmTrace.log("TCU: silent at 18, the engine unit at %02X lists the transmission's values: read there".format(client.engineAt))
                }
            if (init == null) {
                // MY1999–2000 (Impreza GC/GF, Forester SF, Legacy BE/BH early): the engine already speaks SSM2 on the
                // K-line, the TCU still the old SSM1 on its own line; FreeSSM can't read those either. One that has
                // answered in this connection has only gone quiet
                Repo.tcuStatus.value = if (tcuAnswered) TCU_QUIET else "Блок АКПП не отвечает по SSM. На Subaru 1999–2000 годов (Impreza GC/GF, Forester SF, " +
                    "ранние Legacy BE/BH) он работает по старому протоколу SSM1 на другой линии, через K-line его не прочитать " +
                    "(FreeSSM тоже не видит). У механики блока нет, а через часть Bluetooth-адаптеров он недоступен (надёжнее KKL-кабель)"
                tcuNextTryMs = now + 60_000
                return
            }
            // the shared unit's codes and memory are the engine's: as a transmission's of its own they would be read twice
            Repo.tcuInit.value = init.takeIf { tcuInEngine == null }
            Repo.tcuShared.value = tcuInEngine != null
            if (tcuInEngine == null) tcuWatch.setup(init)
            tcuAtfOnly = Repo.settings.tcuAtfOnly
            addrs = tcuList(init)
            tcuAddrs = addrs
            Repo.tcuStatus.value = if (tcuInEngine == null) "АКПП: ROM ${init.romId}"
                else "Отдельного блока АКПП нет: коробкой управляет блок двигателя, её ошибки он хранит вместе со своими"
        }
        if (addrs.isEmpty()) return
        val inEngine = tcuInEngine
        if (Repo.settings.tcuAtfOnly != tcuAtfOnly) {
            tcuAtfOnly = Repo.settings.tcuAtfOnly
            addrs = tcuList(inEngine ?: Repo.tcuInit.value ?: return)
            tcuAddrs = addrs
        }
        val raw = EcuLink.mutex.withLock { client.read(addrs, if (inEngine != null) SsmClient.ECU else SsmClient.TCU) }
        if (raw == null) {
            tcuMisses++
            // 1.0-beta2 added the SportShift switch byte 0x6A wherever the init lists bit 7 of it: a unit that lists
            // it but refuses a request with it timed out on every turn. Two misses before any answer: drop it
            when (tcuMiss(tcuMisses, tcuAnswered, TcuParams.FWD in addrs)) {
                TcuMiss.DROP_FWD -> {
                    tcuNoFwd = true
                    tcuMisses = 0
                    tcuAddrs = addrs.filter { it != TcuParams.FWD }.toIntArray()
                    SsmTrace.log("TCU: no answer with 0x6A, reading without it")
                }
                TcuMiss.BACK_OFF -> {
                    tcuMisses = 0
                    tcuAddrs = null
                    tcuNextTryMs = now + TCU_RETRY_MS
                    Repo.tcu.value = null
                    Repo.tcuHistory.add(TcuSnapshot())
                    Repo.tcuStatus.value = TCU_QUIET
                    SsmTrace.log("TCU: $TCU_MISSES_MAX requests unanswered, values cleared, init again in ${TCU_RETRY_MS / 1000} s")
                }
                TcuMiss.NONE -> Unit
            }
            return
        }
        tcuMisses = 0
        tcuAnswered = true
        // the ticked ones this read lacks only: 0x51 and 0x6D were read twice a turn
        if (inEngine == null) tcuWatch.pollAlongside(client, addrs, raw)
        val t = lockUp(TcuParams.decode(addrs, raw, now, inEngine ?: Repo.tcuInit.value), Repo.live.value, now)
        Repo.tcu.value = t
        tcuReadMs = System.currentTimeMillis()
        beforeTcu = Repo.live.value
        Repo.tcuRate.tick(android.os.SystemClock.elapsedRealtime())
        Repo.tcuHistory.add(t)
    }

    /** A card on the screen or an own alarm goes by the transmission's fast values. */
    private fun tcuWanted() = Repo.tcuShown.value > 0 || TcuAge.Outside.fast() || Repo.customAlarms.value.any { it.on && it.metric in TcuCalm.FAST }

    /** The gear or the selector is on a screen. */
    private fun gearWanted() = Repo.gearShown.value > 0 || TcuAge.Outside.gear()

    /** What to read from the transmission: all it has, or with "only ATF" the temperature and the selector, a much shorter request. */
    private fun tcuList(init: EcuInit): IntArray {
        val all = TcuParams.supported(init).filter { !tcuNoFwd || it != TcuParams.FWD }.toIntArray()
        if (!tcuAtfOnly) return all
        // the selector keeps its switch byte: the SportShift manual gate is bit 7 of it
        return all.filter { it == TcuParams.ATF_OLD || it == TcuParams.ATF_NEW || it == TcuParams.RANGE || it == TcuParams.GEAR ||
            (it == TcuParams.FWD && TcuParams.manualSwitch(init)) }.toIntArray()
    }

    private val lockWatch = LockWatch()

    /** When the transmission's last answer came, and the engine's sample before it: see [settleSlip]. */
    private var tcuReadMs = 0L
    private var beforeTcu: EcuSnapshot? = null

    /** The first engine sample after a transmission's read: its slip worked out anew, by the revs of its own moment. */
    private fun settleSlip(after: EcuSnapshot) {
        val before = beforeTcu ?: return
        beforeTcu = null
        val t = Repo.tcu.value ?: return
        val rpm = LockWatch.rpmAt(before.rpm, before.timeMs, after.rpm, after.timeMs, tcuReadMs) ?: return
        Repo.tcu.value = LockWatch.settled(t, rpm)
    }
    private val tcuPace = TcuAge.Pace()

    /**
     * Converter slip from the engine and turbine speeds, and the lock-up state checked against it: a TCU that
     * keeps commanding full lock-up at a steady speed while the clutch still slips for seconds gets a warning (worn
     * clutch, tired ATF). [live] the engine unit's latest sample (its rpm, speed and time; see LockWatch).
     */
    private fun lockUp(t: TcuSnapshot, live: kg.forester.sg.ssm.EcuSnapshot, now: Long): TcuSnapshot {
        val (slip, lock) = lockWatch.step(t.lockUpPct, t.turbineRpm, live.rpm, live.speedKmh, live.timeMs, now)
        if (lock == LockState.SLIPPING && Repo.settings.feature("atf")) {
            Alerts.raise(
                "lockSlip", "Блокировка гидротрансформатора сильно буксует: проскальзывание %.0f %% при команде %.0f %%. Коробка греется и изнашивается, не нагружайте машину и проверьте ATF и ошибки АКПП"
                    .format(slip, t.lockUpPct), Alerts.Level.WARN, 30 * 60_000L,
            )
        }
        // what the engine did at this read, if its sample is of that moment
        val ratio = live.takeIf { kotlin.math.abs(now - it.timeMs) <= 1500L }?.let { TcuAge.ratio(it) }
        return t.copy(slipPct = slip, lock = lock, holdMs = tcuPace.read(kg.forester.sg.data.Mono.ms(), tcuWanted()), ratio = ratio)
    }

    private fun forceUsbHostMode() {
        // This head unit's OTG controller can get stuck in device mode (seen after toggling USB debugging).
        val f = "/sys/devices/platform/soc/soc:aon/5fff0000.usb/mode_switch"
        // readable and not stuck in device mode (or another unit, where reading it fails the same as su would): no su
        val mode = runCatching { File(f).readText().trim() }.getOrNull()
        if (mode != null && mode != "device") return
        runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "[ \"\$(cat $f)\" = device ] && echo host > $f"))
            // an su that asks or hangs must not hold the pollLoop (the cable would never be picked up again)
            val end = android.os.SystemClock.elapsedRealtime() + 3000
            while (true) {
                try { p.exitValue(); break } catch (_: IllegalThreadStateException) {
                    if (android.os.SystemClock.elapsedRealtime() > end) {
                        p.destroy(); SsmTrace.log("usb host mode: su gave no answer in 3 s"); break
                    }
                    Thread.sleep(100)
                }
            }
        }
    }

    /** Asks Android for [device] when it is time to (see [UsbAsk]); false: not now, the caller comes back. */
    private fun requestUsbPermission(usb: UsbManager, device: android.hardware.usb.UsbDevice): Boolean {
        usbAsk.present(runCatching { usb.deviceList.keys.toSet() }.getOrDefault(setOf(device.deviceName)))
        val inFront = WakeWatch.appOnScreen && WakeWatch.appFocused
        if (!usbAsk.due(device.deviceName, android.os.SystemClock.elapsedRealtime(), inFront)) return false
        SsmTrace.log("usb: asking for %04X:%04X, app in front $inFront".format(device.vendorId, device.productId), keep = true)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags)
        usb.requestPermission(device, pi)
        return true
    }

    // ---- GPS ----

    @Volatile private var lastGpsFixMs = 0L
    @Volatile private var gpsSats = 0
    @Volatile private var gpsCn0: Float? = null
    @Volatile private var gpsStartedMs = 0L
    private var gpsShownMs = 0L

    /** The fixes come here, not on the main thread: there a busy screen held them up and the other way round. */
    private var gpsThread: android.os.HandlerThread? = null
    private val gpsLooper: Looper
        @Synchronized get() = (gpsThread ?: android.os.HandlerThread("gps").also { it.start(); gpsThread = it }).looper

    // for a log sent from a car whose map goes in steps: how the receiver takes its fixes, how they get here, what it is
    private val gpsTaken = GapLog("gps taken", 1500) { SsmTrace.gap(it) }
    private val gpsArrived = GapLog("gps arrived", 1500) { SsmTrace.gap(it) }
    private val sampleGaps = GapLog("ecu sample", 500) { SsmTrace.gap(it) }
    private val linkAwake by lazy { LinkAwake.of(this) }
    private var gpsSourceLogged = ""

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val now = System.currentTimeMillis()
            lastGpsFixMs = now
            Repo.gpsStatus.value = ""
            gpsTaken.tick(l.elapsedRealtimeNanos / 1_000_000)
            gpsArrived.tick(android.os.SystemClock.elapsedRealtime())
            // the time the fix was taken, not when it got here: it gets here 50–300 ms late, unevenly, and the run timer
            // counts between fixes
            val age = (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
            val source = "${l.provider}, speed ${l.hasSpeed()}, bearing ${l.hasBearing()}, late ${age > 1000}"
            if (source != gpsSourceLogged) {
                gpsSourceLogged = source
                SsmTrace.gap("gps fix from $source" + if (age > 1000) ", age ${age.coerceIn(0L, 3000L)} ms" else "")
            }
            val fix = GpsFix(
                speedKmh = if (l.hasSpeed()) l.speed * 3.6f else 0f,
                altitudeM = l.altitude,
                accuracyM = if (l.hasAccuracy()) l.accuracy else 99f,
                satellites = (l.extras?.getInt("satellites") ?: 0).takeIf { it > 0 } ?: gpsSats,
                timeMs = now - age.coerceIn(0L, 3000L),
                bearing = if (l.hasBearing()) l.bearing else null,
                lat = l.latitude, lon = l.longitude, cn0 = gpsCn0, speedKnown = l.hasSpeed(),
                arrivedMs = android.os.SystemClock.elapsedRealtime(), accuracyKnown = l.hasAccuracy(),
            )
            // every fix to the run timer; the screens a couple of times a second (a 10 Hz receiver would redraw them
            // ten times a second)
            if (Repo.settings.feature("perf")) { TraceBuffer.fix(fix); Perf.fix(fix) }
            GpsPath.add(fix) // the trip's km while the ECU is silent
            if (now - gpsShownMs >= 450) { gpsShownMs = now; Repo.gps.value = fix }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) { gpsCheck() }
        override fun onProviderDisabled(provider: String) { gpsCheck() }
    }

    /** Position from the network while GPS has nothing (indoors, just woken up): for the map only, no speed. */
    private val netListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (System.currentTimeMillis() - lastGpsFixMs < 30_000) return
            Repo.gps.value = GpsFix.fromNetwork(
                l.latitude, l.longitude, l.altitude, l.accuracy, l.hasAccuracy(), gpsSats,
                System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime(),
            )
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    /** Satellites seen, the ones in the fix and their signal (dB-Hz), from either listener below. */
    private fun onSatellites(seen: Int, used: List<Float>) {
        gpsSats = used.size
        gpsCn0 = used.sortedDescending().take(4).takeIf { it.size == 4 }?.average()?.toFloat()
        Repo.gnssSats.value = gpsSats to seen
        if (System.currentTimeMillis() - lastGpsFixMs > 5000) {
            Repo.gpsStatus.value = "ищу спутники: видно $seen, в решении $gpsSats"
        }
    }

    // GnssStatus is Android 7.0+: the field is created only there, since on Android 6 the class itself is missing
    private val gnssCallback: Any? by lazy {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) null else object : android.location.GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: android.location.GnssStatus) {
                val n = status.satelliteCount
                onSatellites(n, (0 until n).filter { status.usedInFix(it) }.map { status.getCn0DbHz(it) })
            }
        }
    }

    /** Android 6: the old GpsStatus listener, the same numbers (SNR in place of C/N0). */
    @Suppress("DEPRECATION")
    private val gpsStatusListener = android.location.GpsStatus.Listener { event ->
        if (event != android.location.GpsStatus.GPS_EVENT_SATELLITE_STATUS) return@Listener
        @SuppressLint("MissingPermission")
        val sats = runCatching { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).getGpsStatus(null)?.satellites?.toList() }.getOrNull() ?: return@Listener
        onSatellites(sats.size, sats.filter { it.usedInFix() }.map { it.snr })
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun satellitesListen(lm: LocationManager, on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val cb = gnssCallback as android.location.GnssStatus.Callback
            if (on) runCatching { lm.registerGnssStatusCallback(cb, android.os.Handler(gpsLooper)) }
            else runCatching { lm.unregisterGnssStatusCallback(cb) }
        } else {
            if (on) runCatching { lm.addGpsStatusListener(gpsStatusListener) } else runCatching { lm.removeGpsStatusListener(gpsStatusListener) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        // a phone or tablet out of the car (see IdlePolicy): GPS comes back with the screen, a charger or USB
        if (idle.on) return
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Repo.gpsStatus.value = "нет разрешения на геолокацию: откройте приложение и разрешите"
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.removeUpdates(gpsListener) }
        runCatching { lm.removeUpdates(netListener) }
        satellitesListen(lm, false)
        runCatching {
            // as often as the receiver gives (most 1 Hz, some 5–10 Hz): the run timer goes by GPS from 4 Hz on
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, GpsRate.ms(Addons.on), 0f, gpsListener, gpsLooper)
        }.onFailure { SsmTrace.log("gps: $it") }
        satellitesListen(lm, true)
        if (lm.allProviders.contains(LocationManager.NETWORK_PROVIDER)) runCatching {
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10_000L, 0f, netListener, gpsLooper)
        }
        gpsStartedMs = System.currentTimeMillis()
        gpsCheck()
        SsmTrace.log("gps started, providers ${lm.allProviders}, enabled ${lm.getProviders(true)}")
    }

    @Synchronized
    private fun stopGps() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        runCatching { lm.removeUpdates(gpsListener) }
        runCatching { lm.removeUpdates(netListener) }
        satellitesListen(lm, false)
        gpsThread?.quitSafely()
        gpsThread = null
    }

    /** Why there is no position, for the GPS card and the mini-map. */
    private fun gpsCheck() {
        if (System.currentTimeMillis() - lastGpsFixMs < 5000) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        Repo.gpsStatus.value = when {
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ->
                "нет разрешения на геолокацию: откройте приложение и разрешите"
            !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> "геолокация выключена в настройках Android"
            // keep the satellite count from GnssStatus, but never a stale "no permission" / "switched off"
            else -> Repo.gpsStatus.value.takeIf { it.startsWith("ищу") } ?: "ищу спутники…"
        }
    }

    /**
     * Called every half minute: re-subscribes when GPS has been silent for a minute (after the head unit's sleep
     * the GPS module comes back, but the old subscription often stays dead) and refreshes the status text.
     */
    private fun gpsWatchdog() {
        // idle (a phone out of the car, see IdlePolicy): GPS stopped on purpose, no «gps silent, re-subscribing» every few
        // minutes in the log (startGps refuses while idle); it comes back with idleOver
        if (Repo.settings.demo || idle.on) return
        val now = System.currentTimeMillis()
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val enabled = runCatching { lm.getProviders(true).isNotEmpty() }.getOrDefault(true)
        // the first minute after a subscription gives the receiver its time, whatever the policy says
        if (now - gpsStartedMs < 60_000) { gpsCheck(); return }
        when (gpsRetry.next(now - lastGpsFixMs, now - gpsStartedMs, enabled)) {
            GpsRetry.Act.SUBSCRIBE -> {
                SsmTrace.log("gps silent, re-subscribing (next time in ${gpsRetry.nextGapMs / 60_000} min if still silent)")
                startGps()
            }
            GpsRetry.Act.PROVIDERS_OFF -> {
                SsmTrace.log("gps: no location provider is on in Android, not re-subscribing until one is")
                gpsCheck()
            }
            GpsRetry.Act.NONE -> gpsCheck()
        }
    }

    /** See [GpsRetry]. */
    private val gpsRetry = GpsRetry()

    // ---- notification ----

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        // Android 7.1 (some head units claim 13 and run 7.1 underneath) has no channels
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "ЭБУ", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotification("Подключение…")
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (Build.VERSION.SDK_INT >= 30 &&
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            // Android 14+ refuses some types (e.g. microphone when started at boot): keep the USB part at least.
            try {
                startForeground(1, n, type)
            } catch (e: Exception) {
                runCatching { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            }
        } else {
            startForeground(1, n)
        }
    }

    private var lastNotifMs = 0L
    private fun refreshNotification() {
        lastNotifMs = 0L
        updateNotification()
    }

    private fun updateNotification() {
        val now = System.currentTimeMillis()
        if (now - lastNotifMs < 5000) return
        lastNotifMs = now
        val t = Repo.trip.value
        val text = if (Repo.adapterReleased.value) "Адаптер отпущен для другой программы"
        else t.instPer100?.let { kg.forester.sg.data.DistanceUnits.consumptionText(it) } ?: t.lhNow?.let { "%.1f л/ч".format(it) }
            // no fuel to show (the link is down, or the car gives nothing to count it by): the state of the link
            ?: Repo.linkMessage.value.ifEmpty { "—" }
        getSystemService(NotificationManager::class.java).notify(1, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        return (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this))
            .setContentTitle(getString(R.string.app_name))
            .setContentText(kg.forester.sg.data.tr(text))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .apply {
                // another diagnostic app (BTSSM…) wants the same adapter: let it go from here, and take it back
                if (!Repo.settings.demo) {
                    val (label, action) = if (Repo.adapterReleased.value) "Подключиться" to ACTION_RECONNECT else "Отпустить адаптер" to ACTION_RELEASE
                    addAction(Notification.Action.Builder(null, kg.forester.sg.data.tr(label), PendingIntent.getService(
                        this@EcuService, 2, Intent(this@EcuService, EcuService::class.java).setAction(action),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )).build())
                }
            }
            .addAction(Notification.Action.Builder(null, kg.forester.sg.data.I18n.pick("Выход", "Exit"), PendingIntent.getService(
                this, 1, Intent(this, EcuService::class.java).setAction(ACTION_EXIT), PendingIntent.FLAG_IMMUTABLE
            )).build())
            .build()
    }

    companion object {
        /** The charts' step (see addHistory): under the stream's shortest frame, 64 ms. */
        private const val HISTORY_STEP_MS = 50L

        /** The SSM1 rounds whose pace goes to the log (see [ssm1Session]). */
        private const val PACE_FROM = 10
        private const val PACE_TO = 40

        /**
         * The stream's run between two transmission reads: N × 250 ms as with plain requests, but at least 3 s. Each
         * read stops the stream, and starting it again takes its whole request on the line (44 addresses, ~0.3 s at
         * 4800 baud): every 1.1 s that left a 0.7 s hole in the engine values each second on an FYT unit. An ECU that has
         * fallen silent on a restart ([restartFails], see [StreamRestarts]): every 20 s, the gearbox values a little older
         * rather than the engine's gone for 6 s.
         */
        internal fun fastTcuGapMs(tcuEvery: Int, restartFails: Int = 0): Long =
            maxOf(tcuEvery.coerceAtLeast(1) * 250L, if (restartFails > 0) 20_000L else 3000L)

        /** A freshly opened K-line only listens this long: another tester or gauge polling is heard before our init. */
        private const val LISTEN_FIRST_MS = 1000L
        /** The same on a line where nothing is heard: a stream left running shows within 150 ms, a tester polls several times a second. */
        private const val LISTEN_QUICK_MS = 300L
        /** A sample with the engine turning this long before the ECU's silence: it ran up to it (see engineRanBefore). */
        private const val ENGINE_RAN_MS = 5000L
        /** After the head unit's ACC off: the quiet init this often until the ECU answers or ACC is back. */
        private const val ACC_OFF_INIT_MS = 5000L
        /** Listening to CAN with no diagnostics: how long between two tries of the diagnostics. */
        private const val CAN_ONLY_MS = 10_000L

        /**
         * Consecutive USB write-timeouts the pollLoop puts up with before it resets the USB device on the next pass.
         * Three timeouts at ~1 s each is about 12 s of silence on the screen, which is enough to tell a wedged
         * FTDI from an ignition flicker.
         */
        private const val WRITE_TIMEOUT_STREAK = 3
        /** Write timeouts in a row after which the soft FTDI reset has clearly not helped: the bus reset. */
        private const val WRITE_TIMEOUT_HARD_RESET = 10
        /** A USB error this soon after a stream start, before its first frame, is put down to the stream. */
        private const val STREAM_INIT_BLAME_MS = 5000L
        /** A USB loss this soon after the ECU init is put down to the long requests of the first polls. */
        const val EARLY_USB_LOSS_MS = 15_000L

        /** Whether a USB loss at [nowMs] came within [EARLY_USB_LOSS_MS] of this connection's ECU init at [initAtMs] (0: none yet). */
        fun earlyUsbLoss(initAtMs: Long, nowMs: Long): Boolean = initAtMs > 0L && nowMs - initAtMs in 0..EARLY_USB_LOSS_MS
        /** FTDI vendor request, host-to-device, device recipient: `0x40` per USB spec, used for every FTDI control command. */
        private const val FTDI_VENDOR_OUT = 0x40
        /** CLEAR_FEATURE(ENDPOINT_HALT), USB 2.0 9.4.1: host to device, standard, to an endpoint. */
        private const val USB_RECIP_ENDPOINT_OUT = 0x02
        private const val USB_CLEAR_FEATURE = 0x01
        private const val USB_ENDPOINT_HALT = 0
        /** A chip with no soft reset gets the endpoint halt cleared this many passes before the bus reset. */
        private const val CLEAR_HALT_TRIES = 3

        /**
         * What [resetUsb] tries at a write-timeout streak of [streak], in order, until one is taken: the FTDI soft reset,
         * the endpoint halt cleared, the bus reset. From [WRITE_TIMEOUT_HARD_RESET] (or [CLEAR_HALT_TRIES] passes of the
         * clear for a chip with no soft reset) straight to the bus reset.
         */
        internal fun usbResetPlan(streak: Int, ftdi: Boolean): List<UsbResetStep> = when {
            streak >= WRITE_TIMEOUT_HARD_RESET -> listOf(UsbResetStep.BUS)
            ftdi -> listOf(UsbResetStep.FTDI_SOFT, UsbResetStep.CLEAR_HALT, UsbResetStep.BUS)
            streak < WRITE_TIMEOUT_STREAK + CLEAR_HALT_TRIES -> listOf(UsbResetStep.CLEAR_HALT, UsbResetStep.BUS)
            else -> listOf(UsbResetStep.BUS)
        }
        /** `SIO_RESET_REQUEST`: subcommand goes in wValue. */
        private const val FTDI_SIO_RESET = 0x00
        /** Reset SIO state machine (data flow, flow control, line parameters) without a USB bus reset. */
        private const val FTDI_RESET_SIO = 0
        /** Purge the on-chip RX FIFO. */
        private const val FTDI_RESET_PURGE_RX = 1
        /** Purge the on-chip TX FIFO. */
        private const val FTDI_RESET_PURGE_TX = 2
        /** Transmission requests unanswered in a row: its values go, it is asked again later (see [tcuMiss]). */
        internal const val TCU_MISSES_MAX = 3
        internal const val TCU_RETRY_MS = 30_000L
        /** «Щадящий обмен»: the line quiet this long before each request ([kg.forester.sg.data.Settings.gentlePoll]). */
        internal const val GENTLE_GAP_MS = 250L
        /** The end of the wait for a stream's frame that is waited for apart (see the loop). */
        private const val FRAME_LAST_WAIT_MS = 100L
        /** Misses in a row that make a watched list one the unit refuses. */
        private const val REFUSED = 3
        /** The engine turns, or the starter is on it: under this the battery's voltage is read every round (see [SlowPoll.plan]). */
        private const val TURNING_RPM = 500
        /** The longest turn of values asked one after another that counts as their pace (RrAge.turnMs). */
        private const val TURN_TOP_MS = 10_000L
        /** Watched addresses the ECU refuses in one request with the regular ones: how often they are read apart. */
        private const val WATCH_APART_MS = 1000L
        /** A frame of the stream is of now for the read right after its stop: the stop and the transmission's turn. */
        private const val FRAME_FRESH_MS = 1500L
        private const val TCU_QUIET = "Блок АКПП перестал отвечать, пробую снова"

        /**
         * One more unanswered transmission read ([misses] in a row). 1.0-beta2 added the SportShift switch byte 0x6A
         * wherever the init lists bit 7 of it: a unit that lists it but refuses a request with it timed out on every
         * turn, so two misses before any answer drop it. [TCU_MISSES_MAX]: gone quiet, as an FYT unit's TCU that never
         * answered again (a timeout every turn, a fifth of the stream lost, its last ATF and gear shown as live): its
         * values go, the init is sent again in [TCU_RETRY_MS].
         */
        internal fun tcuMiss(misses: Int, answered: Boolean, fwdInList: Boolean): TcuMiss = when {
            !answered && misses >= 2 && fwdInList -> TcuMiss.DROP_FWD
            misses >= TCU_MISSES_MAX -> TcuMiss.BACK_OFF
            else -> TcuMiss.NONE
        }

        const val CHANNEL = "ecu"
        /** The service runs in this process now. */
        @Volatile var up = false
            private set
        const val ACTION_USB_PERMISSION = "kg.forester.sg.USB_PERMISSION"
        const val ACTION_RESET_TRIP = "kg.forester.sg.RESET_TRIP"
        const val ACTION_START_GPS = "kg.forester.sg.START_GPS"
        /** From the notification: stop everything and close the app. */
        const val ACTION_EXIT = "kg.forester.sg.EXIT"
        /** Let the adapter go for another app, and take it back (notification, the link icon in the header). */
        const val ACTION_RELEASE = "kg.forester.sg.RELEASE_ADAPTER"
        const val ACTION_RECONNECT = "kg.forester.sg.RECONNECT_ADAPTER"
        val exitRequested = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        /** Paired Bluetooth devices worth trying in "Auto". */
        private val OBD_NAMES = listOf("OBD", "ELM", "V-LINK", "VLINK", "KONNWEI", "VGATE", "ICAR", "OBDLINK", "CARISTA", "VEEPEAK",
            "MPC", "MULTITRONICS")

        fun start(ctx: Context, action: String? = null) {
            val i = Intent(ctx, EcuService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }
}

/**
 * Stream restarts each ECU (by ROM) let pass in silence, the line live. A Legacy BP had 104 of 117 stream drops right
 * after a restart (the transmission read in between), one restart in seven, the ECU mute each time until the line was
 * held low. Once: the transmission far less often ([tcuGapMs]); [MAX] times: plain requests for that ROM, which kept
 * its line up far better. An ECU that streams through it all keeps the stream as it was.
 *
 * One mute counts once: the restarts that follow it with no frame in between ([streamed]) are the same silence (a KKL
 * cable on a 4244307006 had two counted 1.6 s apart, and its stream was gone at once).
 *
 * The count lasts a drive: the connections that follow each other less than [DRIVE_GAP_MS] apart. Within it the off
 * decision holds through cable reopens, a service restart or an app relaunch (the Legacy BP's log of 2026-11-16 had
 * 12 session restarts in 65 min, each one starting the 25-address stream afresh before falling back to plain
 * requests); [load] and [save] carry it, with the time of the last connection. The next drive tries the stream again:
 * kept for good (1.0-beta12) it cost Enderold's 572 its fast poll for every drive after one mute in one of them, at
 * 2 rows a second instead of 10. [load] is only called from the constructor; [clock] is the wall clock (the drive
 * spans app restarts), one that went back ends the drive.
 */
internal class StreamRestarts(
    load: () -> Map<String, Long> = { emptyMap() },
    private val save: (Map<String, Long>) -> Unit = { },
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Grows when the owner asks to try the stream once more (the Fast Poll switch on again): the counts go. */
    private val retries: () -> Int = { 0 },
) {
    private var retriesSeen = retries()

    /** [n] silent restarts this drive, the ECU last seen at [atMs] (a connection or a counted restart). */
    private class Count(val n: Int, val atMs: Long)
    private val counts = java.util.concurrent.ConcurrentHashMap<String, Count>().also { m ->
        load().forEach { (rom, at) -> if (rom.isNotBlank()) m[rom] = Count(MAX, at) }
    }
    /** ROMs whose last counted restart has had no frame since. */
    private val mute = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>()) // newKeySet needs API 24

    /** This drive's count for [rom], null when there is none or the drive is over (the entry goes then). */
    private fun count(rom: String, now: Long): Count? {
        val c = counts[rom] ?: return null
        if (now - c.atMs in 0 until DRIVE_GAP_MS) return c
        counts.remove(rom); mute.remove(rom)
        if (c.n >= MAX) persist()
        return null
    }

    private fun persist() = save(counts.filterValues { it.n >= MAX }.mapValues { it.value.atMs })

    /**
     * Asked once per connection: true while this drive's restarts have fallen silent [MAX] times. A connection inside
     * the drive moves its end on, so an ECU that keeps going mute stays on plain requests to the end of it.
     */
    fun off(rom: String): Boolean {
        retried()
        val now = clock()
        val c = count(rom, now) ?: return false
        counts[rom] = Count(c.n, now)
        if (c.n < MAX) return false
        persist()
        return true
    }

    /** The owner asked for the stream once more (the Fast Poll switch on again): the counts go. */
    private fun retried() { retries().let { if (it != retriesSeen) { retriesSeen = it; counts.clear(); mute.clear() } } }

    /** A frame came on the stream: the next silent restart is another mute. */
    fun streamed(rom: String) { mute.remove(rom) }

    /**
     * No frame since the stream was started again ([run] 0) though it ran in this connection ([frameSeen]), and our
     * start and stop came back off a live line ([ignored], see KLineTransport.ignoredRequests: not the ignition off).
     * Returns how many such mutes this ROM has had this drive, 0 when this restart is not one or the same mute goes on.
     * On the [MAX]-th one the ROM is saved so a service restart or an app relaunch inside the drive doesn't try the
     * stream again.
     */
    fun silent(rom: String, run: Int, frameSeen: Boolean, ignored: Int): Int {
        if (run > 0 || !frameSeen || ignored < 2) return 0
        val now = clock()
        val n = (count(rom, now)?.n ?: 0) + 1
        if (!mute.add(rom)) return 0
        counts[rom] = Count(n, now)
        if (n == MAX) persist()
        return n
    }

    /**
     * The last silent restart counted for [rom] was no mute after all: the ECU did not come back (the ignition turned
     * off with the engine running looks the same on the wire, see UnitPower). Taken back, so two key-offs within a drive
     * don't turn the stream off for the next one.
     */
    fun forget(rom: String) {
        if (!mute.remove(rom)) return
        val c = counts[rom] ?: return
        val wasOff = c.n >= MAX
        if (c.n <= 1) counts.remove(rom) else counts[rom] = Count(c.n - 1, c.atMs)
        if (wasOff) persist()
    }

    fun tcuGapMs(rom: String, tcuEvery: Int) = EcuService.fastTcuGapMs(tcuEvery, counts[rom]?.n ?: 0)

    /**
     * Silent restarts of [rom] counted this drive (see [StreamCare.fragile]). An entry of a drive that is over, or from
     * before the switch was turned on again, counts nothing: asked at the ECU init before [off] (CodeWatch's fragile
     * first look), the last drive's saved count made the first connection of the next one fragile.
     */
    fun silentCount(rom: String): Int { retried(); return count(rom, clock())?.n ?: 0 }

    /**
     * [silentCount] inside a connection (the loop asks at every frame): no expiry. The ECU has answered all along, so a
     * connection longer than [DRIVE_GAP_MS] is still the drive; read through [count] the entry went at 30 min with the
     * saved «off», and a ROM made fragile by its restarts had the code look and the transmission stop its stream again.
     */
    fun silentCountInDrive(rom: String): Int { retried(); return counts[rom]?.n ?: 0 }

    companion object {
        const val MAX = 2
        /** No connection to the ROM this long: the car stood, the next connection is another drive. */
        const val DRIVE_GAP_MS = 30 * 60_000L
    }
}

/**
 * The ticked («Датчики») parameters in the fast-poll stream, per connection. Each one has answered in a read of its
 * own, but the stream asks for them together with the regular list in one request, which no read has proven: an ECU
 * with a limit of addresses per request lets that longer request pass in silence (a Legacy GT 2004 ROM 3C04504316 fell
 * silent on a 64-address stream, 40 regular and 24 watched ones, three times in a row). Enderold ticked three
 * parameters on his 572 in 1.0-beta13 and the stream was gone at once: the silence was taken for the ECU's and cost the
 * fast poll for the connection, and the switch didn't bring it back.
 *
 * Now a stream with watched addresses that gives no frame at all, though that list never streamed in this connection,
 * is put down to them: the stream goes on with the regular list only ([dropped]), the watched ones are read on their
 * own between two stream runs, and the silence counts neither as the ECU's mute ([StreamRestarts]) nor as an ECU that
 * doesn't stream. A new list of ticks ([listChanged]) is tried in the stream again.
 */
internal class StreamExtras {
    /** The stream carries the regular list only: the watched addresses silenced it, or are on [trial] for it. */
    var dropped = false
        private set
    /**
     * Dropped after one silent stream, not yet shown to be theirs: the next stream, the regular list alone, tells. A
     * frame from it and they stay out; silence too, and it was the ECU's (a mute at the connection's first stream).
     */
    var trial = false
        private set
    /** A frame came on a stream with the watched addresses in it: that list streams, a later silence is the ECU's. */
    private var proven = false
    /** [silent] has just put them back: for the log, once. */
    private var cleared = false

    /**
     * This list of watched addresses streamed for this ECU in an earlier connection of this run (set by the service
     * before each start): a silence that dropped it in this one is more likely the ECU's mute at the start (Z259PJUQ,
     * 2026-12-20 07:44: the 13 watched ones that had streamed for 19 minutes stayed out after a reconnect, read apart
     * every 10 s). It goes back in once ([backIn]).
     */
    var before = false
    /** [backIn] has put the list back once in this connection. */
    private var backed = false

    /** The list is out of the stream only until it starts anew ([shorten]). */
    var shortRun = false
        private set
    /** Streams that came up only without the list, though it has never streamed itself. */
    private var shortOnly = 0

    /** The last tries of a start an ECU keeps losing go without the watched addresses; they go back in at the next start ([freshStart]). */
    fun shorten() {
        if (dropped) return
        dropped = true
        shortRun = true
    }

    /**
     * The first frame of the stream that [shorten] left the watched addresses out of. Three lost starts with the list are chance once in 14 times on the A41009, and it goes
     * back in; [SHORT_ONLY] times over and never a frame with it, and the list itself is what the ECU lets pass.
     */
    fun shortUp() {
        if (shortRun && !proven && !before && ++shortOnly >= SHORT_ONLY) shortRun = false
    }

    /** The stream is about to start anew, not for another try. */
    fun freshStart() { if (shortRun) { shortRun = false; dropped = false } }

    fun listChanged() {
        sides = SIDES_ALL; sidesProven = false; shortRun = false; shortOnly = 0; dropped = false; trial = false; proven = false; backed = false
        guardOut = false; guardTrial = false; guardProven = false; moreOk = 0; moreBad = 0; moreTries = 0
    }

    /**
     * How many addresses of the rest of the watched list stream beside the guard's few, found by halves: with the whole
     * list the stream of SVCDLGHS (58 addresses, 2026-12-26) was silent, with the guard's it ran (38), and what is in
     * between was never tried: the boost the ECU asks for and the pressure of its own were read apart every 15 to 45 s.
     * One try at a start that comes anyway (the transmission's turn, the list's own), [MORE_TRIES] silent ones at most;
     * each costs the values about a second and a half. [moreBad]: the fewest known silent, 0 while none is.
     */
    var moreOk = 0
        private set
    var moreBad = 0
        private set
    private var moreTries = 0

    /** How many more addresses the stream about to start may take, [left] of the list being out of it. Not on a [fragile] ECU. */
    fun moreRoom(left: Int, fragile: Boolean): Int {
        if (!guardIn() || !guardProven || left <= 0 || fragile) return 0
        val top = if (moreBad in 1..left) moreBad else left
        return if (moreTries >= MORE_TRIES || top - moreOk < MORE_STEP) minOf(moreOk, left) else moreOk + (top - moreOk + 1) / 2
    }

    /** What an earlier connection found out about this list ([StreamMoreMemory]): the stream starts with it at once. */
    fun moreKnown(ok: Int, bad: Int) {
        if (dropped || proven || (ok <= 0 && bad <= 0)) return
        dropped = true; guardProven = true
        moreOk = ok; moreBad = bad; moreTries = if (bad - ok in 1 until MORE_STEP) MORE_TRIES else 0
    }

    /**
     * The guard's few safety-critical values (the knock FBKC, FLKC and IAM, the boost pressure and the target AFR, see
     * EngineGuard.streamRoles) ride in the stream while the rest of the watched list is [dropped]: read apart only once a
     * minute on a fragile ECU (StreamPlan.watchApartDue), the knock beeps lagged by up to a minute. Not while the regular
     * list alone is on [trial], nor once they silenced a stream themselves ([guardOut]).
     */
    fun guardIn(): Boolean = dropped && !trial && !guardOut
    /** The guard's addresses silenced the stream of the regular list with them: out for the connection. */
    var guardOut = false
        private set
    /**
     * The camshafts' other sides (EngineGuard.sideRoles) beside the guard's few: 2 the angles and the valves' currents,
     * 1 the angles, 0 none. A stream silent with them loses the currents first, then the angles, then the guard's own.
     */
    var sides = SIDES_ALL
        private set
    /** A frame came on a stream with the sides in it. */
    private var sidesProven = false
    /** [guardOut] not yet shown to be theirs: the next stream, the regular list alone, tells (as [trial]). */
    private var guardTrial = false
    /** A frame came on a stream with the guard's addresses in it. */
    private var guardProven = false

    /**
     * At a start of the stream: a list dropped here though it streamed [before] goes back in, once a connection (true:
     * for the log). Silent again and [silent] drops it for the connection. One never seen to stream gets the same one
     * try [SECOND_TRY_MS] after it was dropped ([droppedForMs]; 0 on a fragile ECU: none): the first stream after an
     * earlier run's was stopped may fall silent on its own, and the list was read apart for the whole drive.
     */
    fun backIn(droppedForMs: Long = 0L): Boolean {
        // (not once a part of it has been silent too: the whole is no less so)
        if (!dropped || trial || backed || (moreBad > 0 && !before) || !(before || droppedForMs >= SECOND_TRY_MS)) return false
        backed = true; dropped = false
        return true
    }

    /** A frame came on a stream that had watched addresses in it ([withExtras]), or on the regular list alone. */
    fun framed(withExtras: Boolean, withGuard: Boolean = false, withSides: Boolean = false, withMore: Int = 0) {
        if (withMore > moreOk) moreOk = withMore
        if (withSides) sidesProven = true
        if (withGuard) guardProven = true
        if (withExtras) proven = true else if (trial) trial = false
        if (!withGuard && guardTrial) guardTrial = false
    }

    /**
     * The stream started with watched addresses ([withExtras]) or without them gave no frame since its start ([run]
     * 0) and was stopped: true when that is put down to the watched addresses, which leave the stream (on [trial]).
     * The regular list alone silent as well on that trial: the watched ones go back in ([takeCleared]) and false,
     * the silence is handled as the ECU's.
     */
    fun silent(withExtras: Boolean, run: Int, withGuard: Boolean = false, withSides: Int = 0, withMore: Int = 0): Boolean {
        if (withMore > moreOk && run == 0) { moreBad = withMore; moreTries++; return true }
        if (withExtras) {
            if (run > 0 || proven) return false
            dropped = true; trial = true
            return true
        }
        if (withSides > 0 && run == 0 && !sidesProven) { sides = withSides - 1; return true }
        // the regular list with the guard's few ([guardIn]): as the watched list, put down to them once
        if (withGuard) {
            if (run > 0 || guardProven) return false
            guardOut = true; guardTrial = true
            return true
        }
        if (guardTrial && run == 0) { guardTrial = false; guardOut = false; sides = SIDES_ALL }
        if (trial && run == 0) { trial = false; dropped = false; cleared = true }
        return false
    }

    /** Once after [silent] put the watched addresses back: the regular list was silent as well. */
    fun takeCleared(): Boolean = cleared.also { cleared = false }

    companion object {
        /** See [shortUp]. */
        const val SHORT_ONLY = 2
        /** A watched list that silenced its stream is tried in it once more after this. */
        const val SECOND_TRY_MS = 3 * 60_000L

        /** At most this many of the guard's addresses ride in a stream whose watched list is [dropped] (see [guardIn]). */
        const val GUARD_ROOM = 12
        /** And of the camshafts' sides: three angles and four currents, a byte each ([sides]). */
        const val SIDES_ROOM = 7
        const val SIDES_ALL = 2
        /** The search for more ([moreRoom]) ends this close, and after this many silent streams. */
        const val MORE_STEP = 4
        const val MORE_TRIES = 3

        /**
         * The Fast Poll switch turned on again ([retry] has moved on from [seen]) while this connection polls with
         * plain requests ([fast] off) on a K-line: the stream is tried at once.
         */
        fun retryNow(seen: Int, retry: Int, fast: Boolean, switchOn: Boolean, kline: Boolean) = retry != seen && !fast && switchOn && kline

        /**
         * The addresses [base] lacks of the [groups] (each one parameter's addresses), in their order, as long as a
         * group fits in [room] as a whole; one that doesn't is left out, a smaller one after it may still fit.
         */
        fun fit(base: IntArray, groups: List<IntArray>, room: Int): IntArray {
            val have = LinkedHashSet<Int>(base.toList())
            val out = ArrayList<Int>()
            for (g in groups) {
                val new = g.filter { it !in have && it !in out }.distinct()
                if (out.size + new.size > room) continue
                out += new
            }
            return out.toIntArray()
        }
    }
}

/**
 * ECUs (by ROM) whose stream gave not a single frame on [MAX] connections running, for the rest of the drive. Серёга's
 * Legacy BP (ROM 2F04207006) goes mute every 10-20 s and is brought back by holding the K-line low; each new
 * connection tried its 36-address stream again, 1.5 s of silence and a stop every time ("no stream from this ECU (0
 * answers)" 89 times in 11 logs of 2026-11-24..29, not one frame), on a line that has a few seconds between two
 * mutes. A frame resets the count; the Fast Poll switch on again ([clear]) tries the stream at once.
 */
internal class StreamNever(private val clock: () -> Long = { System.currentTimeMillis() }) {
    /** Silent streams in a row per ROM, and when the last one was. */
    private val silent = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()

    /** A stream to [rom] gave no frame at all since its start. */
    fun silent(rom: String) { silent[rom] = ((count(rom)) + 1) to clock() }

    /** A frame came from [rom]: it streams. */
    fun streamed(rom: String) { silent.remove(rom) }

    /** Asked once per connection: true when [rom]'s stream stays off (for the drive: see [StreamRestarts.DRIVE_GAP_MS]). */
    fun off(rom: String) = count(rom) >= MAX

    fun clear() = silent.clear()

    /** The count, none once the car has stood a while since the last silent stream (another drive tries again). */
    private fun count(rom: String): Int {
        val (n, at) = silent[rom] ?: return 0
        if (clock() - at !in 0 until StreamRestarts.DRIVE_GAP_MS) { silent.remove(rom); return 0 }
        return n
    }

    companion object { const val MAX = 3 }
}

/** See [EcuService.tcuMiss]. */
internal enum class TcuMiss { NONE, DROP_FWD, BACK_OFF }

/**
 * Autostart: a real boot, a "quick boot", or ACC on after the FYT/Teyes head unit slept (those units mostly
 * sleep instead of shutting down, so BOOT_COMPLETED alone is not enough). Which ACC broadcast a given firmware
 * sends varies, so several known ones are listed in the manifest.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        kg.forester.sg.RunTrail.note("boot receiver: ${intent.action}")
        SsmTrace.log("boot receiver: ${intent.action}", keep = true)
        Repo.init(context)
        val s = Repo.settings
        // after an update the service was running before: it comes back whatever the autostart says
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        // «при пуске двигателя»: the service this starts belongs to a wake, a running engine may be a remote start's
        if (!updated) WakeWatch.broadcastWake()
        // Android 12+ refuses a foreground service started from the background (ACC_ON is no boot broadcast): logged, the
        // app's own start or the activity brings it up then
        if (updated || s.autostartService || s.autostartApp) {
            runCatching { EcuService.start(context) }.onFailure { SsmTrace.log("boot receiver: service start refused: $it", keep = true) }
        }
        if (intent.action in WakeWatch.ACC_OFF_ACTIONS || WakePolicy.why(intent.action ?: "") == WakePolicy.Why.ACC) HeadUnitSign.accSeen()
        // allowed from the background only with "display over other apps" (Android 10+)
        if (!updated) WakeWatch.openApp(context, intent.action ?: "boot")
    }
}

/**
 * One CSV file per engine run in Android/data/kg.forester.sg/files/logs; columns as chosen on the «Лог» screen. «Time»
 * first is ms from the start of the file, as in RomRaider logs (EcuEdit and the like choke on epoch ms); «epoch_ms»
 * last is the wall clock. The start, to the second, is the file name.
 */
class CsvLogger(ctx: Context, val extras: List<RrParam> = emptyList(), suffix: String = "") {
    val file: File
    private val w: FileWriter
    private var lines = 0
    val columns: List<LogColumn> = LogColumns.enabled()
    /** The header's style when the file began: a change starts a new file, as a change of columns does. */
    val fullNames = Repo.settings.logFullNames
    private val clock = LogClock(System.currentTimeMillis(), kg.forester.sg.data.Mono.ms())
    private val t0 = clock.t0

    init {
        val dir = File(ctx.getExternalFilesDir(null), "logs").apply { mkdirs() }
        val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(t0)) + suffix + ".csv"
        file = File(dir, name)
        w = FileWriter(file)
        // a ticked parameter has its full RomRaider name either way: «P12 Engine Speed rpm»
        w.write(LogColumns.header(LogColumns.names(columns, fullNames) + extras.map { p -> "${p.id} ${p.nameEn} ${p.units}".trim().replace(',', ' ') }) + "\n")
    }

    /** [fresh]: a frame of the dyno's fast poll, and what it read itself; null: a full read. */
    fun write(s: kg.forester.sg.ssm.EcuSnapshot, g: GpsFix?, lh: Double?, t: TcuSnapshot?, extra: Map<String, Double> = emptyMap(), fresh: Set<String>? = null) {
        val row = LogRow(s, g, lh, t, Repo.guard.value)
        val values = (if (fresh == null) columns.map { it.get(row) } else LogColumns.pullCells(columns, row, fresh)) + extras.map { p ->
            extra[p.id]?.takeIf { fresh == null || DynoPoll.isFresh("rr:${p.id}", fresh) || DynoPoll.isFresh(p.id, fresh) }?.let { v ->
                if (kotlin.math.abs(v) >= 1e7) "%.6g".format(Locale.US, v)
                else "%.4f".format(Locale.US, v).trimEnd('0').trimEnd('.')
            } ?: ""
        }
        val time = clock.time(s.timeMs, System.currentTimeMillis(), kg.forester.sg.data.Mono.ms())
        w.write(LogColumns.line(s.timeMs, t0, values.joinToString(","), time) + "\n")
        if (++lines % 20 == 0) w.flush()
    }

    /** The unit's clock was set since this file began (see [LogClock]). */
    fun clockMoved() = clock.moved(System.currentTimeMillis(), kg.forester.sg.data.Mono.ms())

    /** What is written so far to the disk, from any thread: the writer has its own lock. */
    fun flush() { runCatching { w.flush() } }

    fun close() {
        runCatching { w.flush(); w.close() }
    }
}

/** The steps of [EcuService]'s USB reset after write timeouts, cheapest first (see EcuService.usbResetPlan). */
internal enum class UsbResetStep { FTDI_SOFT, CLEAR_HALT, BUS }
