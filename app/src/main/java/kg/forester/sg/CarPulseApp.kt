package kg.forester.sg

import android.app.Application
import kg.forester.sg.ssm.SsmTrace
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The earliest code of the process, before any activity or service: the crash handler goes in here. */
class CarPulseApp : Application() {
    /**
     * Before the content providers (androidx.startup, the FileProvider) and Application.onCreate: a crash there showed
     * Android's dialog and left no trace of ours.
     */
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        runCatching { CrashLog.install(this, base) }
    }

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // before any service: an ECU left in the middle of a write is not to be asked anything
        runCatching { kg.forester.sg.ecuflash.EcuFlash.look(this) }
        // before anything goes online: Android 6–7.0 don't trust Let's Encrypt by themselves (see TlsRoots)
        kg.forester.sg.service.TlsRoots.install(this)
        // how the previous run ended when it left no crash trace (a kill, an ANR, a native crash), and a watch on the
        // main thread that logs where it is stuck before Android's ANR kills the process
        RunTrail.start(this, CrashLog.version)
        MainWatch.onFrozen = { ms, now -> kg.forester.sg.service.FreezeNote.frozen(this, ms, now) }
        MainWatch.start()
        Thread({
            ExitInfo.logNew(this)
            // the only trace of a native crash on Android 10 units (no ExitInfo there): the system log of our own uid
            runCatching { SystemLogCrashes.scan(this) }
            // a head unit that ended the last run as it changed its source for the radio
            runCatching { kg.forester.sg.service.audio.SourceSwitch.afterRestart(this) }
        }, "exit-info").apply { isDaemon = true; start() }
        // Before any service or activity: Android brings EcuService back by itself (a sticky service after the head unit's
        // sleep or a killed process) and its fields read Repo.settings while it is being constructed, before its onCreate.
        // beta11 crashed that way at ignition off (BK7Y68V2 and Роман, 2026-11-18): «lateinit property settings has not
        // been initialized» in EcuService.<init>. Repo.init is idempotent, MainActivity and EcuService still call it.
        kg.forester.sg.data.Repo.init(this)
        kg.forester.sg.service.AlertOutside.init(this)
        kg.forester.sg.data.AutoDisplay.installed.value =
            runCatching { packageManager.getPackageInfo(kg.forester.sg.data.AutoDisplay.HOST, 0); true }.getOrDefault(false)
    }
}

/**
 * A crash leaves its stack trace: in the exchange log at once (kept, not in the polling lines) and in a file that the next
 * start puts back into the log, since the in-memory log dies with the process. Then the handler that was there before
 * (Android's: the crash dialog, the exit reason) goes on as without it.
 */
object CrashLog {
    private const val FILE = "last-crash.txt"
    /** A deep recursion or a long cause chain must not fill the log. */
    private const val MAX_LINES = 120
    private const val MAX_CHARS = 16_000

    /** The installed versionName, known after [install]. */
    var version = "?"
        private set

    /** [ctx]: the base context while the application is still being attached (its own methods don't work yet). */
    fun install(app: Application, ctx: android.content.Context = app) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        version = ver
        runCatching { SsmTrace.init(ctx) }
        CrashHistory.init(ctx.filesDir)
        Thread.setDefaultUncaughtExceptionHandler(Handler(ctx.filesDir, ver, prev))
        restore(ctx.filesDir)?.let {
            SsmTrace.log("the previous run crashed:\n$it", keep = true)
            // kept for the logs of the next runs too: a second crash soon after must not take this one with it
            CrashHistory.add("the run before crashed:\n$it")
        }
    }

    /** The stack trace as it goes to the log: the thread, the exception and its causes, cut at [MAX_LINES]. */
    fun text(thread: String, t: Throwable, version: String, at: Long): String {
        val sw = java.io.StringWriter()
        t.printStackTrace(java.io.PrintWriter(sw))
        val lines = sw.toString().trimEnd().lines()
        val kept = lines.take(MAX_LINES).joinToString("\n").take(MAX_CHARS)
        val cut = if (lines.size > MAX_LINES || kept.length >= MAX_CHARS) "\n  … ${lines.size} lines in all" else ""
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(at))
        // the unit's Android going down takes every app with it: not an error of ours to look for (8N9TN2Y8, twice at the boot)
        val system = generateSequence(t) { it.cause }.take(10).any { it.javaClass.simpleName.startsWith("DeadSystem") }
        return "CRASH $time CarPulse $version, thread \"$thread\"${if (system) " (the unit's own system went down, not the app)" else ""}: $kept$cut"
    }

    /** The trace saved by the run before, once: the file goes. */
    fun restore(dir: File): String? {
        val f = File(dir, FILE)
        if (!f.isFile) return null
        val t = runCatching { f.readText() }.getOrNull()
        f.delete()
        return t?.takeIf { it.isNotBlank() }
    }

    fun save(dir: File, text: String) {
        File(dir, FILE).writeText(text)
    }

    /** [hold]: the ECU is being written. The process then lives on until that is over, with whatever else is broken in it. */
    class Handler(
        private val dir: File, private val version: String, private val prev: Thread.UncaughtExceptionHandler?,
        private val hold: () -> Boolean = { kg.forester.sg.ecuflash.EcuFlash.writing },
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(th: Thread, e: Throwable) {
            // nothing here may throw: the previous handler must run whatever happens
            try {
                val t = text(th.name, e, version, System.currentTimeMillis())
                runCatching { save(dir, t) }
                runCatching { SsmTrace.log(t, keep = true) }
                runCatching { RunTrail.note("crash in \"${th.name}\": $e") }
                // the report is saved by now
                runCatching { kg.forester.sg.service.EcuLink.stopStreamOnCrash() }
                while (hold()) Thread.sleep(100)
            } catch (_: Throwable) {
            }
            if (prev != null) prev.uncaughtException(th, e)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }
}
