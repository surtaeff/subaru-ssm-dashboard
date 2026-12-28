package kg.forester.sg

import android.content.Context
import kg.forester.sg.ssm.SsmTrace
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The crashes and abrupt ends of the last days, kept in a file of their own: the in-memory log dies with the process, and
 * [CrashLog.restore] used to delete its trace once the next start had put it into that log. A unit in a crash loop
 * (Evgen's BK7Y68V2, 2026-11-22: a crash, a sticky restart, a second crash 30 s later, «снова произошел сбой») lost the
 * first trace with the second process, and the log sent from the third run showed only the end of the second. Every sent
 * log now carries these, whichever run it comes from.
 */
object CrashHistory {
    const val FILE = "crash-history.txt"
    /** Older than this nobody asks about any more. */
    const val KEEP_MS = 3 * 24 * 3600_000L
    const val MAX_ENTRIES = 6
    const val MAX_ENTRY_CHARS = 6000
    private const val MARK = "=== "

    /** [run]: the process that wrote it ([RUN]), 0 for an entry of a version that didn't say. */
    data class Entry(val atMs: Long, val text: String, val run: Long = 0L)

    fun parse(s: String): List<Entry> {
        val out = ArrayList<Entry>()
        var at = -1L
        var run = 0L
        val body = StringBuilder()
        fun flush() {
            if (at >= 0 && body.isNotBlank()) out += Entry(at, body.toString().trimEnd(), run)
            body.setLength(0)
        }
        for (line in s.lines()) {
            val head = if (line.startsWith(MARK)) line.removePrefix(MARK).trim().split(' ') else null
            val t = head?.getOrNull(0)?.toLongOrNull()
            if (head != null && t != null && head.size <= 2) {
                flush(); at = t; run = head.getOrNull(1)?.toLongOrNull() ?: 0L
            } else if (at >= 0) body.append(line).append('\n')
        }
        flush()
        return out
    }

    fun format(list: List<Entry>): String = list.joinToString("") { "$MARK${it.atMs} ${it.run}\n${it.text}\n" }

    /**
     * [list] and [text] at [nowMs] from the process [run]: the old ones out, [MAX_ENTRIES] kept (in the order they came,
     * not by their clock; which ones, see [fitted]), a huge one cut. One "from the future" stays: a head unit without a
     * clock battery starts at some default date, and the entries of before the restart are no older for that.
     */
    fun added(list: List<Entry>, text: String, nowMs: Long, run: Long = RUN): List<Entry> {
        val t = text.trimEnd().let { if (it.length > MAX_ENTRY_CHARS) it.take(MAX_ENTRY_CHARS) + "\n  … cut" else it }
        // a line that starts like the separator must not split the entry when it is read back
        val safe = t.lines().joinToString("\n") { if (it.startsWith(MARK)) " $it" else it }
        return fitted(list.filter { fresh(it, nowMs) } + Entry(nowMs, safe, run))
    }

    /**
     * Over [MAX_ENTRIES] the runs the person swiped away go first, then the ends without a cause, then the oldest. In the
     * logs of 2026-12 such ends came some fifteen to one crash, and a day of them (five on Алекс's unit, 2026-12-28) took
     * the places of the traces this file is for.
     */
    private fun fitted(list: List<Entry>): List<Entry> {
        val out = list.toMutableList()
        while (out.size > MAX_ENTRIES) {
            val i = out.indexOfFirst { causeless(it.text) && RunTrail.swipedAway(it.text) }.takeIf { it >= 0 }
                ?: out.indexOfFirst { causeless(it.text) }.takeIf { it >= 0 } ?: 0
            out.removeAt(i)
        }
        return out
    }

    /** Only the trail of a run that ended: no trace in it, no crash named, and the main thread not stuck at its end. */
    fun causeless(text: String): Boolean {
        if (!text.startsWith(RunTrail.PREVIOUS)) return false
        val last = text.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
        return !RunTrail.namesCrash(text) && "main thread blocked" !in last && "main thread still blocked" !in last
    }

    /** Not older than [KEEP_MS] at [nowMs]; one stamped later than [nowMs] counts as fresh (the clock went back). */
    private fun fresh(e: Entry, nowMs: Long) = nowMs - e.atMs <= KEEP_MS

    /**
     * The entries worth showing at [nowMs]: of other processes than [run] (the ones of this process are in its log
     * already). By the process, not the clock, which may have gone back since.
     */
    fun recent(list: List<Entry>, nowMs: Long, run: Long): List<Entry> =
        list.filter { fresh(it, nowMs) && it.run != run }

    /** The block a sent log ends with, "" when there is nothing. */
    fun section(list: List<Entry>): String {
        if (list.isEmpty()) return ""
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        return "\n--- crashes and abrupt ends of earlier runs (last 3 days) ---\n" +
            list.joinToString("\n") { "[${fmt.format(Date(it.atMs))}]\n${it.text}" } + "\n"
    }

    @Volatile private var dir: File? = null

    /** Where the file is, from the process start on. */
    fun init(filesDir: File) { if (dir == null) dir = filesDir }

    @Synchronized
    fun add(text: String, nowMs: Long = System.currentTimeMillis()) {
        val d = dir ?: return
        runCatching {
            val f = File(d, FILE)
            val old = if (f.isFile) parse(f.readText()) else emptyList()
            f.writeText(format(added(old, text, nowMs)))
        }
    }

    @Synchronized
    fun read(): List<Entry> {
        val f = dir?.let { File(it, FILE) } ?: return emptyList()
        return runCatching { if (f.isFile) parse(f.readText()) else emptyList() }.getOrDefault(emptyList())
    }

    /** This process, in its entries: what this run logged itself is not repeated in its own sent logs. */
    val RUN: Long = (java.util.Random().nextLong() and Long.MAX_VALUE).coerceAtLeast(1L)

    /** For a sent log: the block of the earlier runs' crashes. */
    fun sectionNow(): String = section(recent(read(), System.currentTimeMillis(), RUN))
}

/**
 * The system's own log of a crash, read at the next start: a native crash (SIGSEGV in a library: "Fatal signal" and the
 * backtrace of debuggerd) and a Java crash that came before [CrashLog] was installed leave nothing in our files, and the
 * Teyes/FYT sprd units are Android 10 (SDK 29), so [ExitInfo] has nothing for them either. An app may read the log lines of
 * its own uid, and the crash buffer keeps them across processes until the unit reboots. Only fatal lines and the Java
 * crash lines are asked for, each once (the newest stamp seen is kept).
 */
object SystemLogCrashes {
    private const val PREFS = "diag"
    private const val SEEN = "logcatSeen"
    private const val BOOT = "logcatBoot"
    private const val UP = "logcatUptime"
    /** Only lines of processes that name this app: a unit whose logcat shows every app's (root, a system build) too. */
    const val PACKAGE = "kg.forester.sg"
    const val MAX_LINES = 150
    const val LINE_CHARS = 300
    private const val WAIT_MS = 8000L

    private val STAMP = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})""")

    fun stamp(line: String): String? = STAMP.find(line)?.groupValues?.get(1)

    private val PID = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}\s+(\d+)\s""")

    /**
     * The lines of the processes that name [pkg] somewhere (threadtime: the pid is the column after the stamp): the
     * crashing one's own ("Fatal signal … (kg.forester.sg)", "Process: kg.forester.sg"), and debuggerd's for it
     * (">>> kg.forester.sg <<<"). Other apps' crashes stay out.
     */
    fun ours(lines: List<String>, pkg: String = PACKAGE): List<String> {
        val pids = lines.mapNotNull { l -> if (l.contains(pkg)) PID.find(l)?.groupValues?.get(1) else null }.toSet()
        if (pids.isEmpty()) return emptyList()
        return lines.filter { l -> PID.find(l)?.groupValues?.get(1) in pids }
    }

    /**
     * The unit has started anew since the last scan: its boot count moved ([count] -1 where Android has none, before
     * 7.0), or the time since boot is less than at that scan. Then the stamp seen means nothing: the clock of a unit
     * without a clock battery starts again at some default date, and the log is new anyway.
     */
    fun bootChanged(savedCount: Int, count: Int, savedUpMs: Long, upMs: Long): Boolean =
        (savedCount >= 0 && count >= 0 && savedCount != count) || (savedUpMs >= 0 && upMs < savedUpMs)

    /** Is the stamp [a] later than [b] ("MM-dd HH:mm:ss.SSS"), across a new year too. */
    fun after(a: String, b: String): Boolean = when {
        b.isEmpty() -> true
        a.startsWith("01") && b.startsWith("12") -> true
        a.startsWith("12") && b.startsWith("01") -> false
        else -> a > b
    }

    /** The lines after [seen], at most [MAX_LINES] (the newest), and the new [seen]. */
    fun fresh(lines: List<String>, seen: String): Pair<List<String>, String> {
        val stamped = lines.mapNotNull { l -> stamp(l)?.let { it to l } }
        val new = stamped.filter { after(it.first, seen) }
        val last = new.lastOrNull()?.first ?: seen
        return new.takeLast(MAX_LINES).map { it.second.trimEnd().take(LINE_CHARS) } to last
    }

    /** What a person reading the log needs: the crash lines, or a word that there were none (and whether reading worked). */
    fun report(new: List<String>, readable: Boolean, error: String?): String = when {
        error != null -> "crash scan: the system log can't be read here ($error)"
        new.isNotEmpty() -> "crash in the system log (an earlier run of this app):\n" + new.joinToString("\n") { "  $it" }
        readable -> "crash scan: no crash of this app in the system log"
        else -> "crash scan: the system log gave nothing"
    }

    /** The command: fatal lines of any tag and the Java crash's own, from the crash buffer and the usual ones. */
    fun command(withCrashBuffer: Boolean): List<String> =
        listOf("logcat", "-d", "-v", "threadtime") +
            (if (withCrashBuffer) listOf("-b", "crash") else emptyList()) +
            listOf("-b", "main", "-b", "system", "AndroidRuntime:E", "DEBUG:F", "libc:F", "*:F")

    /** At the start, off the main thread. */
    fun scan(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val count = if (android.os.Build.VERSION.SDK_INT >= 24)
            runCatching { android.provider.Settings.Global.getInt(ctx.contentResolver, "boot_count", -1) }.getOrDefault(-1) else -1
        val up = android.os.SystemClock.elapsedRealtime()
        val rebooted = bootChanged(sp.getInt(BOOT, -1), count, sp.getLong(UP, -1L), up)
        val seen = if (rebooted) "" else sp.getString(SEEN, "").orEmpty()
        sp.edit().putInt(BOOT, count).putLong(UP, up).apply()
        var out = run(command(true))
        // a logcat that doesn't know the crash buffer (old firmware) refuses the whole command
        if (out.isFailure || out.getOrNull()?.any { it.contains("Unknown buffer", true) || it.contains("Invalid buffer", true) } == true) {
            out = run(command(false))
        }
        val lines = out.getOrNull()
        if (lines == null) {
            SsmTrace.log(report(emptyList(), false, out.exceptionOrNull()?.toString()?.take(120)), keep = true)
            return
        }
        val (new, last) = fresh(ours(lines), seen)
        if (rebooted || last != seen) sp.edit().putString(SEEN, last).apply()
        val text = report(new, lines.isNotEmpty(), null)
        SsmTrace.log(text, keep = true)
        if (new.isNotEmpty()) {
            CrashHistory.add(text)
            RunTrail.note("crash lines found in the system log: ${new.size}")
        }
    }

    private fun run(cmd: List<String>): Result<List<String>> = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        // logcat -d ends by itself; a firmware whose logcat hangs must not keep this thread
        val guard = Thread({
            try { Thread.sleep(WAIT_MS); p.destroy() } catch (_: InterruptedException) {}
        }, "logcat-guard").apply { isDaemon = true; start() }
        try {
            p.inputStream.bufferedReader().useLines { seq -> seq.take(20_000).toList() }
        } finally {
            guard.interrupt()
            runCatching { p.destroy() }
        }
    }
}

/**
 * Android takes the home screen away from an app that crashes while it is the home screen: AppErrors clears the
 * preferred home activity of a non-system home process that crashed, «to prevent a repeatedly crashing app from blocking
 * the user». So after a crash at the ignition CarPulse is no longer the home screen (Иван, TG #993: «при каждом запуске
 * двигателя сбрасывается установка приложения как главный экран»). The app can't take it back by itself (that needs root
 * or the person's choice): it notices the loss at the next start and tells the person where to set it again.
 */
object HomeWatch {
    private const val PREFS = "diag"
    private const val WAS = "wasHome"
    const val ALERT_ID = "home-lost"
    const val TEXT = "CarPulse больше не главный экран: Android снимает этот выбор, когда приложение аварийно закрывается. " +
        "Вернуть: Настройки → Система → «Главный экран магнитолы»"

    /** Was the home screen at the last look and isn't now. */
    fun lost(was: Boolean, now: Boolean) = was && !now

    /** At each process start, with what Android says now. */
    fun check(ctx: Context, home: Boolean) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val was = sp.getBoolean(WAS, false)
        if (was != home) sp.edit().putBoolean(WAS, home).apply()
        if (!lost(was, home)) return
        val line = "home app: CarPulse was the home screen and isn't any more (Android clears it after a crash of the home app)"
        SsmTrace.log(line, keep = true)
        RunTrail.note(line)
        CrashHistory.add(line)
        runCatching {
            kg.forester.sg.service.Alerts.raise(ALERT_ID, TEXT, kg.forester.sg.service.Alerts.Level.INFO, 0L, speak = false)
        }
    }

    /** The person chose it, or the stock launcher, in the settings: no alert for that. */
    fun chosen(ctx: Context, home: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(WAS, home).apply()
    }
}
